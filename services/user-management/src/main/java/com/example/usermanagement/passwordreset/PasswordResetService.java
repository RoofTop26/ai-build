package com.example.usermanagement.passwordreset;

import com.example.usermanagement.audit.AuditEventType;
import com.example.usermanagement.audit.AuditService;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.InvalidTokenException;
import com.example.usermanagement.auth.LoginAttemptService;
import com.example.usermanagement.auth.PasswordFingerprint;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.auth.TokenService.ResetClaims;
import com.example.usermanagement.user.User;
import com.example.usermanagement.user.UserRepository;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Forgot-password request and reset (design 6.3, 6.5). Never logs tokens, links, passwords or email addresses. */
@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    /** Matches the JDBC serverTimezone, so updated_at is written like the rest of the legacy schema. */
    private static final ZoneId DB_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final UserRepository users;
    private final ForgotPasswordLimiter limiter;
    private final TokenService tokens;
    private final PasswordResetMailer mailer;
    private final SessionRevocationService revocations;
    private final LoginAttemptService attempts;
    private final AuditService audit;
    private final PasswordEncoder encoder;
    private final Clock clock;

    public PasswordResetService(UserRepository users, ForgotPasswordLimiter limiter, TokenService tokens,
            PasswordResetMailer mailer, SessionRevocationService revocations, LoginAttemptService attempts,
            AuditService audit, PasswordEncoder encoder, Clock clock) {
        this.users = users;
        this.limiter = limiter;
        this.tokens = tokens;
        this.mailer = mailer;
        this.revocations = revocations;
        this.attempts = attempts;
        this.audit = audit;
        this.encoder = encoder;
        this.clock = clock;
    }

    /** Silent for unknown, ambiguous or cooling-down emails; only the IP limit and Redis errors surface. */
    public void requestReset(String email, String ip) {
        String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        limiter.checkIp(ip);
        if (!limiter.tryAcquireEmail(normalized)) {
            return;
        }
        Optional<User> found = lookup(normalized);
        Long accountId = null;
        if (found.isPresent()) {
            User user = found.get();
            accountId = user.getId();
            String token = tokens.issueReset(user.getId(), PasswordFingerprint.of(user.getPassword())).value();
            try {
                mailer.sendResetLink(user.getEmail(), token);
            } catch (TaskRejectedException e) {
                log.warn("Password reset mail dropped: mail queue is full (account {})", accountId);
            }
        }
        audit.record(AccountRealm.USER, AuditEventType.PASSWORD_RESET_REQUESTED, null, accountId, null, ip);
    }

    private Optional<User> lookup(String normalizedEmail) {
        try {
            return users.findByNormalizedEmail(normalizedEmail);
        } catch (IncorrectResultSizeDataAccessException e) {
            log.warn("Password reset skipped: the email matches more than one account");
            return Optional.empty();
        }
    }

    /** Sets the new password if the token still matches the current hash; the token then stops working. */
    @Transactional(noRollbackFor = InvalidResetTokenException.class)
    public void resetPassword(String token, String newPassword, String ip) {
        ResetClaims claims;
        try {
            claims = tokens.parseReset(token);
        } catch (InvalidTokenException e) {
            failed(null, ip);
            throw new InvalidResetTokenException();
        }
        Long id = claims.accountId();
        User user = users.findByIdForUpdate(id).orElse(null);
        if (user == null || !fingerprintMatches(claims.fingerprint(), PasswordFingerprint.of(user.getPassword()))) {
            failed(id, ip);
            throw new InvalidResetTokenException();
        }
        user.applyPasswordReset(encoder.encode(newPassword), LocalDateTime.ofInstant(clock.instant(), DB_ZONE));
        users.saveAndFlush(user);
        // Fail closed: a Redis error here rolls the reset back (503).
        revocations.revokeAllSessions(AccountRealm.USER, id);
        raiseCutoffAfterCommit(id);
        attempts.clear(AccountRealm.USER, user.getUsername());
        audit.record(AccountRealm.USER, AuditEventType.PASSWORD_RESET, user.getUsername(), id, null, ip);
    }

    /**
     * Writes the cut-off again once the new hash is committed, at the commit instant (the store keeps the later
     * value). A sign-in that read the old hash before the commit started before this cut-off and is refused
     * (AuthService). The reset is already committed, so a Redis error here is logged and not thrown; the
     * in-transaction cut-off still ends every earlier session.
     */
    private void raiseCutoffAfterCommit(long accountId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    revocations.revokeAllSessions(AccountRealm.USER, accountId);
                } catch (RuntimeException e) {
                    log.warn("Could not raise the session cut-off after a password reset (account {}): {}", accountId,
                            e.getClass().getSimpleName());
                }
            }
        });
    }

    private void failed(Long accountId, String ip) {
        audit.record(AccountRealm.USER, AuditEventType.PASSWORD_RESET_FAILED, null, accountId, null, ip);
    }

    private static boolean fingerprintMatches(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
