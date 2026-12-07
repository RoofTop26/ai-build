package com.example.usermanagement.auth;

import com.example.usermanagement.admin.Admin;
import com.example.usermanagement.admin.AdminRepository;
import com.example.usermanagement.audit.AuditEventType;
import com.example.usermanagement.audit.AuditService;
import com.example.usermanagement.auth.TokenService.TokenPair;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Admin sign-in (research R5, R6): generic failures, timing equalized for unknown usernames, and a
 * temporary lock after repeated failures that behaves identically for known and unknown usernames.
 */
@Service
public class AuthService {

    static final int BCRYPT_MAX_BYTES = 72;

    private final AdminRepository admins;
    private final PasswordEncoder encoder;
    private final TokenService tokens;
    private final AuditService audit;
    private final LoginAttemptService attempts;
    private final String dummyHash;

    public AuthService(AdminRepository admins, PasswordEncoder encoder, TokenService tokens, AuditService audit,
            LoginAttemptService attempts) {
        this.admins = admins;
        this.encoder = encoder;
        this.tokens = tokens;
        this.audit = audit;
        this.attempts = attempts;
        this.dummyHash = encoder.encode("timing-equalizer-not-a-real-password");
    }

    public LoginResult login(String rawUsername, String password, String ip) {
        String username = normalize(rawUsername);
        // Reserve the attempt before any lookup, so a locked identifier is refused the same way whether or not
        // the account exists, and even when the password is correct (FR-005, FR-006).
        Duration locked = attempts.acquire(username);
        if (locked.isPositive()) {
            audit.record(AuditEventType.LOCKED, username, null, null, ip);
            throw new AccountLockedException(locked);
        }
        if (password == null || password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            fail(username, null, ip);
        }
        Admin admin = admins.findByNormalizedUsername(username).orElse(null);
        boolean usable = admin != null && admin.isActive() && admin.getPassword() != null;
        // Always run exactly one BCrypt comparison so response time does not reveal whether the account exists.
        boolean matches = encoder.matches(password, usable ? admin.getPassword() : dummyHash);
        if (!usable || !matches) {
            fail(username, admin == null ? null : admin.getId(), ip);
        }
        attempts.recordSuccess(username);
        TokenPair pair = tokens.issueForLogin(admin.getId());
        audit.record(AuditEventType.LOGIN_SUCCESS, username, admin.getId(), pair.sessionId(), ip);
        return new LoginResult(admin, pair);
    }

    /** Active admin for an authenticated request, or 401 if the account is gone or deactivated. */
    public Admin currentAdmin(long adminId) {
        return admins.findById(adminId)
                .filter(Admin::isActive)
                .orElseThrow(() -> new InvalidTokenException("admin not available"));
    }

    private void fail(String username, Long adminId, String ip) {
        Duration lock = attempts.recordFailure(username);
        audit.record(AuditEventType.LOGIN_FAILURE, username, adminId, null, ip);
        if (lock.isPositive()) {
            audit.record(AuditEventType.LOCKED, username, adminId, null, ip);
        }
        // The failure that reaches the limit still answers with the generic error; the next attempt gets 429.
        throw new InvalidCredentialsException();
    }

    static String normalize(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    public record LoginResult(Admin admin, TokenPair tokens) {
    }
}
