package com.example.usermanagement.auth;

import com.example.usermanagement.config.AuthProperties;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/**
 * Failed sign-in counting and temporary lock (research R5), kept in Redis per realm under
 * {@code <prefix>:fail:<username>} and {@code <prefix>:lock:<username>}, prefix {@code admin-login} or
 * {@code user-login} (002 research U4), so the two portals never share a counter.
 *
 * <p>Each attempt is reserved atomically before the password is checked ({@link #acquire}), so concurrent
 * requests can never run more than {@code maxAttempts} checks per lock period. Any Redis error fails closed
 * with {@link ServiceUnavailableException}.
 */
@Service
public class LoginAttemptService {

    /** KEYS: fail, lock. ARGV: max attempts, lock ms. Returns remaining lock ms, or 0 when the attempt may run. */
    private static final RedisScript<Long> ACQUIRE = RedisScript.of("""
            local ttl = redis.call('PTTL', KEYS[2])
            if ttl > 0 then return ttl end
            if ttl == -1 then
              redis.call('PEXPIRE', KEYS[2], ARGV[2])
              return tonumber(ARGV[2])
            end
            local n = redis.call('INCR', KEYS[1])
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            if n > tonumber(ARGV[1]) then
              redis.call('SET', KEYS[2], '1', 'PX', ARGV[2])
              redis.call('DEL', KEYS[1])
              return tonumber(ARGV[2])
            end
            return 0
            """, Long.class);

    /** KEYS: fail, lock. ARGV: max attempts, lock ms. Locks once the limit is reached; returns lock ms or 0. */
    private static final RedisScript<Long> FAIL = RedisScript.of("""
            local n = tonumber(redis.call('GET', KEYS[1]) or '0')
            if n >= tonumber(ARGV[1]) then
              redis.call('SET', KEYS[2], '1', 'PX', ARGV[2])
              redis.call('DEL', KEYS[1])
              return tonumber(ARGV[2])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final String maxAttempts;
    private final String lockMillis;

    public LoginAttemptService(StringRedisTemplate redis, AuthProperties.Lockout lockout) {
        this.redis = redis;
        this.maxAttempts = String.valueOf(lockout.maxAttempts());
        this.lockMillis = String.valueOf(lockout.lockDuration().toMillis());
    }

    /** Reserves one attempt. Returns {@link Duration#ZERO} if it may proceed, otherwise the remaining lock. */
    public Duration acquire(AccountRealm realm, String username) {
        return run(ACQUIRE, realm, username);
    }

    /** Records a failed attempt. Returns the lock period if this failure reached the limit, else ZERO. */
    public Duration recordFailure(AccountRealm realm, String username) {
        return run(FAIL, realm, username);
    }

    /** Clears the failure counter after a successful sign-in. */
    public void recordSuccess(AccountRealm realm, String username) {
        try {
            redis.delete(failKey(realm, normalize(username)));
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
    }

    /** Removes both the failure counter and the lock, e.g. after a password reset. */
    public void clear(AccountRealm realm, String username) {
        String user = normalize(username);
        try {
            redis.delete(List.of(failKey(realm, user), lockKey(realm, user)));
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
    }

    private Duration run(RedisScript<Long> script, AccountRealm realm, String username) {
        String user = normalize(username);
        Long millis;
        try {
            millis = redis.execute(script, List.of(failKey(realm, user), lockKey(realm, user)), maxAttempts,
                    lockMillis);
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
        if (millis == null) {
            throw new ServiceUnavailableException();
        }
        return Duration.ofMillis(millis);
    }

    private static String failKey(AccountRealm realm, String username) {
        return realm.lockoutKeyPrefix() + ":fail:" + username;
    }

    private static String lockKey(AccountRealm realm, String username) {
        return realm.lockoutKeyPrefix() + ":lock:" + username;
    }

    private static String normalize(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }
}
