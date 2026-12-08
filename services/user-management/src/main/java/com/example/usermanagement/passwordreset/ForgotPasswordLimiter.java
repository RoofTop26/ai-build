package com.example.usermanagement.passwordreset;

import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.config.PasswordResetProperties;
import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/**
 * Forgot-password rate limits kept in Redis: per IP under {@code user-forgot-ip:<ip>} (counter with a window,
 * rejected with {@link TooManyRequestsException}) and per email under {@code user-forgot:<email>} (cooldown
 * marker, the caller stays silent). Any Redis error fails closed with {@link ServiceUnavailableException}.
 */
@Service
public class ForgotPasswordLimiter {

    /** KEYS: counter. ARGV: max requests, window ms. Returns 0 when allowed, else the remaining window ms. */
    private static final RedisScript<Long> CHECK_IP = RedisScript.of("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then
              redis.call('PEXPIRE', KEYS[1], ARGV[2])
            end
            if n <= tonumber(ARGV[1]) then return 0 end
            local ttl = redis.call('PTTL', KEYS[1])
            if ttl < 0 then
              redis.call('PEXPIRE', KEYS[1], ARGV[2])
              ttl = tonumber(ARGV[2])
            end
            return ttl
            """, Long.class);

    private final StringRedisTemplate redis;
    private final String maxRequests;
    private final String windowMillis;
    private final Duration emailCooldown;

    public ForgotPasswordLimiter(StringRedisTemplate redis, PasswordResetProperties props) {
        this.redis = redis;
        this.maxRequests = String.valueOf(props.ipMaxRequests());
        this.windowMillis = String.valueOf(props.ipWindow().toMillis());
        this.emailCooldown = props.emailCooldown();
    }

    /** Counts one request from the IP; throws {@link TooManyRequestsException} past the limit. */
    public void checkIp(String ip) {
        Long millis;
        try {
            millis = redis.execute(CHECK_IP, List.of("user-forgot-ip:" + ip), maxRequests, windowMillis);
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
        if (millis == null) {
            throw new ServiceUnavailableException();
        }
        if (millis > 0) {
            throw new TooManyRequestsException(Duration.ofMillis(millis));
        }
    }

    /** Returns true if the email may be processed now; false while it is still cooling down. */
    public boolean tryAcquireEmail(String normalizedEmail) {
        Boolean acquired;
        try {
            acquired = redis.opsForValue().setIfAbsent("user-forgot:" + normalizedEmail, "1", emailCooldown);
        } catch (RuntimeException e) {
            throw new ServiceUnavailableException();
        }
        if (acquired == null) {
            throw new ServiceUnavailableException();
        }
        return acquired;
    }
}
