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
 * its remaining life; {@code revoked:account:<role>:<id>} holds an account-wide cut-off (see
 * {@link #revokeAllSessions}). Any Redis error fails closed with {@link ServiceUnavailableException}.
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

    private static final String MILLIS_PREFIX = "ms:";

    /**
     * KEYS: account cut-off key. ARGV: cut-off epoch ms, ttl ms. Stores {@code ms:<epochMillis>} unless the stored
     * cut-off (either format, see {@link #parseCutoff}) is already at or after it. Returns 1 if written, else 0.
     */
    private static final RedisScript<Long> RAISE_CUTOFF = RedisScript.of("""
            local current = redis.call('GET', KEYS[1])
            if current then
              local stored
              if string.sub(current, 1, 3) == 'ms:' then
                stored = tonumber(string.sub(current, 4))
              else
                local seconds = tonumber(current)
                if seconds then stored = seconds * 1000 + 999 end
              end
              if stored and stored >= tonumber(ARGV[1]) then return 0 end
            end
            redis.call('SET', KEYS[1], 'ms:' .. ARGV[1], 'PX', ARGV[2])
            return 1
            """, Long.class);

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
     * Ends every session of an account by storing a cut-off for the maximum session life, after which every older
     * token has expired anyway. The cut-off is the current instant in epoch milliseconds, stored as
     * {@code ms:<epochMillis>}; a stored cut-off is never lowered (a later one replaces it, an earlier one is
     * ignored), so the in-transaction and after-commit writes of a password reset can arrive in any order.
     */
    public void revokeAllSessions(AccountRealm realm, long accountId) {
        try {
            redis.execute(RAISE_CUTOFF, List.of(accountKey(realm, accountId)),
                    String.valueOf(clock.instant().toEpochMilli()), String.valueOf(sessionLife.toMillis()));
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
    }

    /**
     * True when a cut-off exists for the account and the token was issued at or before it. JWT {@code iat} has
     * whole-second precision, so the comparison is by second and inclusive: a token issued in the cut-off's second
     * is refused.
     */
    public boolean isRevokedByCutoff(AccountRealm realm, long accountId, Instant issuedAt) {
        return cutoffMillis(realm, accountId)
                .map(cutoff -> issuedAt.getEpochSecond() <= Math.floorDiv(cutoff, 1000L))
                .orElse(false);
    }

    /**
     * True when a cut-off exists for the account and a sign-in that started at {@code start} began at or before it
     * (millisecond precision): the password it checked may be the one the cut-off replaced.
     */
    public boolean startedAtOrBeforeCutoff(AccountRealm realm, long accountId, Instant start) {
        return cutoffMillis(realm, accountId).map(cutoff -> start.toEpochMilli() <= cutoff).orElse(false);
    }

    /**
     * The stored cut-off in epoch ms. Values written before the millisecond format are plain epoch seconds and are
     * read as the last millisecond of that second, which keeps their inclusive whole-second meaning. An unreadable
     * value fails closed (treated as "now or later").
     */
    private Optional<Long> cutoffMillis(AccountRealm realm, long accountId) {
        String cutoff;
        try {
            cutoff = redis.opsForValue().get(accountKey(realm, accountId));
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
        if (cutoff == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(parseCutoff(cutoff));
        } catch (NumberFormatException e) {
            return Optional.of(Long.MAX_VALUE);
        }
    }

    private static long parseCutoff(String value) {
        if (value.startsWith(MILLIS_PREFIX)) {
            return Long.parseLong(value.substring(MILLIS_PREFIX.length()));
        }
        return Math.addExact(Math.multiplyExact(Long.parseLong(value), 1000L), 999L);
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
