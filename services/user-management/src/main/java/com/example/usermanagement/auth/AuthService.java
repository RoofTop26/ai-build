package com.example.usermanagement.auth;

import com.example.usermanagement.audit.AuditEventType;
import com.example.usermanagement.audit.AuditService;
import com.example.usermanagement.auth.TokenService.RefreshClaims;
import com.example.usermanagement.auth.TokenService.TokenPair;
import com.example.usermanagement.config.AuthProperties;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Sign-in, renewal and sign-out for every realm (research R5, R6; 002 research U1). Generic failures, timing
 * equalized for unknown usernames, and a temporary lock after repeated failures that behaves identically for known
 * and unknown usernames. Accounts are read through one {@link AccountDirectory} per realm.
 */
@Service
public class AuthService {

    static final int BCRYPT_MAX_BYTES = 72;

    private final Map<AccountRealm, AccountDirectory> directories = new EnumMap<>(AccountRealm.class);
    private final PasswordEncoder encoder;
    private final TokenService tokens;
    private final AuditService audit;
    private final LoginAttemptService attempts;
    private final SessionRevocationService revocations;
    private final Duration reuseGrace;
    private final Clock clock;
    private final String dummyHash;

    public AuthService(List<AccountDirectory> directories, PasswordEncoder encoder, TokenService tokens,
            AuditService audit, LoginAttemptService attempts, SessionRevocationService revocations,
            AuthProperties.Jwt jwt, Clock clock) {
        for (AccountDirectory directory : directories) {
            if (this.directories.put(directory.realm(), directory) != null) {
                throw new IllegalStateException("two account directories for realm " + directory.realm());
            }
        }
        this.encoder = encoder;
        this.tokens = tokens;
        this.audit = audit;
        this.attempts = attempts;
        this.revocations = revocations;
        this.reuseGrace = jwt.refreshReuseGrace();
        this.clock = clock;
        this.dummyHash = encoder.encode("timing-equalizer-not-a-real-password");
    }

    public LoginResult login(AccountRealm realm, String rawUsername, String password, String ip) {
        String username = normalize(rawUsername);
        // Reserve the attempt before any lookup, so a locked identifier is refused the same way whether or not
        // the account exists, and even when the password is correct (FR-005, FR-006).
        Duration locked = attempts.acquire(realm, username);
        if (locked.isPositive()) {
            audit.record(realm, AuditEventType.LOCKED, username, null, null, ip);
            throw new AccountLockedException(locked);
        }
        if (password == null || password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            fail(realm, username, null, ip);
        }
        // Taken before the account (and its password hash) is read: a password reset whose cut-off is at or after
        // this instant may have replaced the hash this attempt is about to check.
        Instant authStart = clock.instant();
        AuthAccount account = directory(realm).findByNormalizedUsername(username).orElse(null);
        // Realms that reveal inactivity (users) still check the password of an inactive account; the others
        // treat it like an unknown username (001).
        boolean checkable = account != null && account.passwordHash() != null
                && (account.active() || realm.revealInactive());
        // Always run exactly one BCrypt comparison so response time does not reveal whether the account exists.
        boolean matches = encoder.matches(password, checkable ? account.passwordHash() : dummyHash);
        if (!checkable || !matches) {
            fail(realm, username, account == null ? null : account.id(), ip);
        }
        if (!account.active()) {
            // 002 research U3: the caller proved the password, so tell them the account is not activated and
            // clear the failure counter; no session is started.
            attempts.recordSuccess(realm, username);
            audit.record(realm, AuditEventType.LOGIN_INACTIVE, username, account.id(), null, ip);
            throw new AccountInactiveException();
        }
        TokenPair pair = tokens.issueForLogin(realm, account.id());
        // Checked after the tokens are issued: either this read sees the reset's cut-off, or the cut-off is written
        // later and is then at or after the tokens' iat, so the token checks refuse them.
        if (revocations.startedAtOrBeforeCutoff(realm, account.id(), authStart)) {
            supersededByReset(realm, username, account.id(), ip);
        }
        attempts.recordSuccess(realm, username);
        audit.record(realm, AuditEventType.LOGIN_SUCCESS, username, account.id(), pair.sessionId(), ip);
        return new LoginResult(account, pair);
    }

    /**
     * Rotates a refresh token of the given realm (research R2, R8; 002 U2). A token of another realm is refused.
     * A token is single-use: reuse within the grace window after its rotation is refused without ending the session
     * (another tab may have rotated it a moment ago); later reuse is treated as theft and revokes the whole session.
     * The session's absolute expiry is never extended.
     */
    public LoginResult refresh(AccountRealm realm, String refreshToken, String ip) {
        RefreshClaims claims;
        try {
            claims = tokens.parseRefresh(refreshToken);
        } catch (InvalidTokenException e) {
            audit.record(realm, AuditEventType.REFRESH_FAILURE, null, null, null, ip);
            throw new RefreshRejectedException(true);
        }
        String sid = claims.sessionId();
        if (claims.realm() != realm) {
            // Wrong portal: refuse without touching the other portal's session.
            audit.record(realm, AuditEventType.REFRESH_FAILURE, null, null, sid, ip);
            throw new RefreshRejectedException(true);
        }
        if (revocations.isSessionRevoked(sid)) {
            audit.record(realm, AuditEventType.REFRESH_FAILURE, null, claims.accountId(), sid, ip);
            throw new RefreshRejectedException(true);
        }
        if (revocations.isRevokedByCutoff(realm, claims.accountId(), claims.issuedAt())) {
            revocations.revokeSession(sid);
            audit.record(realm, AuditEventType.REFRESH_FAILURE, null, claims.accountId(), sid, ip);
            throw new RefreshRejectedException(true);
        }
        AuthAccount account = directory(realm).findById(claims.accountId()).filter(AuthAccount::active).orElse(null);
        if (account == null) {
            revocations.revokeSession(sid);
            audit.record(realm, AuditEventType.REFRESH_FAILURE, null, claims.accountId(), sid, ip);
            throw new RefreshRejectedException(true);
        }
        Optional<Instant> rotatedAt = revocations.claimRotation(claims.tokenId(), claims.expiresAt());
        if (rotatedAt.isPresent()) {
            if (!clock.instant().isAfter(rotatedAt.get().plus(reuseGrace))) {
                audit.record(realm, AuditEventType.REFRESH_FAILURE, account.username(), account.id(), sid, ip);
                throw new RefreshRejectedException(false);
            }
            revocations.revokeSession(sid);
            audit.record(realm, AuditEventType.REFRESH_REUSE, account.username(), account.id(), sid, ip);
            throw new RefreshRejectedException(true);
        }
        return new LoginResult(account, tokens.rotate(claims));
    }

    /** Ends the caller's session server-side; other sessions of the same account are not affected. */
    public void logout(AccountPrincipal principal, String ip) {
        revocations.revokeSession(principal.sessionId());
        audit.record(principal.realm(), AuditEventType.LOGOUT, null, principal.accountId(), principal.sessionId(), ip);
    }

    /** Active account for an authenticated request, or 401 if the account is gone or no longer active. */
    public AuthAccount currentAccount(AccountRealm realm, long accountId) {
        return directory(realm).findById(accountId)
                .filter(AuthAccount::active)
                .orElseThrow(() -> new InvalidTokenException("account not available"));
    }

    private AccountDirectory directory(AccountRealm realm) {
        AccountDirectory directory = directories.get(realm);
        if (directory == null) {
            throw new IllegalStateException("no account directory for realm " + realm);
        }
        return directory;
    }

    private void fail(AccountRealm realm, String username, Long accountId, String ip) {
        Duration lock = attempts.recordFailure(realm, username);
        audit.record(realm, AuditEventType.LOGIN_FAILURE, username, accountId, null, ip);
        if (lock.isPositive()) {
            audit.record(realm, AuditEventType.LOCKED, username, accountId, null, ip);
        }
        // The failure that reaches the limit still answers with the generic error; the next attempt gets 429.
        throw new InvalidCredentialsException();
    }

    /**
     * The password matched a hash that a concurrent password reset has replaced. Answer like bad credentials but
     * leave the lockout counter as the attempt reservation left it: the caller did know the (old) password, so it
     * is not counted as a failure, and not cleared either.
     */
    private void supersededByReset(AccountRealm realm, String username, long accountId, String ip) {
        audit.record(realm, AuditEventType.LOGIN_FAILURE, username, accountId, null, ip);
        throw new InvalidCredentialsException();
    }

    static String normalize(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    public record LoginResult(AuthAccount account, TokenPair tokens) {
    }
}
