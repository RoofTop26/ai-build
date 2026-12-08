package com.example.usermanagement.auth;

import com.example.usermanagement.config.AuthProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/**
 * Server-side session state in Redis (data-model.md): {@code revoked:sid:<sid>} marks an ended session for the
 * maximum session life; {@code revoked:jti:<jti>} holds the rotation time (epoch ms) of a used refresh token for
 * its remaining life. Any Redis error fails closed with {@link ServiceUnavailableException}.
 */
@Service
public class SessionRevocationService {

    /** KEYS: jti key. ARGV: now ms, ttl ms. Returns the stored rotation time if already used, else nil (claimed). */
    private static final RedisScript<String> CLAIM = RedisScript.of("""
            local used = redis.call('GET', KEYS[1])
            if used then return used end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            return false
            """, String.class);

    private final StringRedisTemplate redis;
    private final Duration sessionLife;
    private final Clock clock;

    public SessionRevocationService(StringRedisTemplate redis, AuthProperties.Jwt jwt, Clock clock) {
        this.redis = redis;
        this.sessionLife = jwt.refreshTokenTtl();
        this.clock = clock;
    }

    public void revokeSession(String sessionId) {
        try {
            redis.opsForValue().set(sidKey(sessionId), "1", sessionLife);
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
    }

    public boolean isSessionRevoked(String sessionId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(sidKey(sessionId)));
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
    }

    /**
     * Ends every session of an account: tokens issued at or before now (whole seconds) are refused. The cut-off
     * lives for the maximum session life, after which every older token has expired anyway.
     */
    public void revokeAllSessions(AccountRealm realm, long accountId) {
        try {
            redis.opsForValue().set(accountKey(realm, accountId), String.valueOf(clock.instant().getEpochSecond()),
                    sessionLife);
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
    }

    /** True when a cut-off exists for the account and the token was issued at or before it. */
    public boolean isRevokedByCutoff(AccountRealm realm, long accountId, Instant issuedAt) {
        String cutoff;
        try {
            cutoff = redis.opsForValue().get(accountKey(realm, accountId));
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
        if (cutoff == null) {
            return false;
        }
        try {
            return issuedAt.getEpochSecond() <= Long.parseLong(cutoff);
        } catch (NumberFormatException e) {
            // Unreadable marker: fail closed.
            return true;
        }
    }

    /**
     * Atomically marks a refresh token as used. Returns empty when this call is the first use (the caller may
     * rotate), or the time of the earlier rotation when the token was already used.
     */
    public Optional<Instant> claimRotation(String tokenId, Instant refreshExpiresAt) {
        Instant now = clock.instant();
        long ttl = Math.max(1_000, Duration.between(now, refreshExpiresAt).toMillis());
        String previous;
        try {
            previous = redis.execute(CLAIM, List.of(jtiKey(tokenId)), String.valueOf(now.toEpochMilli()),
                    String.valueOf(ttl));
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
        if (previous == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.ofEpochMilli(Long.parseLong(previous)));
        } catch (NumberFormatException e) {
            // Unreadable marker: treat as an old reuse so the caller revokes rather than rotates.
            return Optional.of(Instant.EPOCH);
        }
    }

    private static String sidKey(String sessionId) {
        return "revoked:sid:" + sessionId;
    }

    private static String accountKey(AccountRealm realm, long accountId) {
        return "revoked:account:" + realm.role() + ":" + accountId;
    }

    private static String jtiKey(String tokenId) {
        return "revoked:jti:" + tokenId;
    }
}
