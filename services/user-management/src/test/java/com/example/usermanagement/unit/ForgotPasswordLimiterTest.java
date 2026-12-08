package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.config.PasswordResetProperties;
import com.example.usermanagement.passwordreset.ForgotPasswordLimiter;
import com.example.usermanagement.passwordreset.TooManyRequestsException;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** ForgotPasswordLimiter against a real Redis (Testcontainers), with short durations. */
@Testcontainers
class ForgotPasswordLimiterTest {

    private static final Duration COOLDOWN = Duration.ofSeconds(1);
    private static final Duration WINDOW = Duration.ofSeconds(2);

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;
    private ForgotPasswordLimiter limiter;

    @BeforeAll
    static void connect() {
        factory = templateFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll
    static void disconnect() {
        factory.destroy();
    }

    @BeforeEach
    void setUp() {
        redis.getRequiredConnectionFactory().getConnection().serverCommands().flushAll();
        limiter = new ForgotPasswordLimiter(redis, props());
    }

    private static PasswordResetProperties props() {
        return new PasswordResetProperties(Duration.ofMinutes(15), COOLDOWN, 10, WINDOW);
    }

    private static LettuceConnectionFactory templateFactory(String host, int port) {
        LettuceConnectionFactory f = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        f.afterPropertiesSet();
        f.start();
        return f;
    }

    @Test
    void eleventhIpRequestInTheWindowIsRejectedWithRetryAfter() {
        for (int i = 1; i <= 10; i++) {
            limiter.checkIp("1.2.3.4");
        }

        assertThatThrownBy(() -> limiter.checkIp("1.2.3.4"))
                .isInstanceOfSatisfying(TooManyRequestsException.class, e ->
                        assertThat(e.retryAfter()).isPositive().isLessThanOrEqualTo(WINDOW))
                .hasMessage("Bạn đã gửi quá nhiều yêu cầu. Vui lòng thử lại sau.");
        assertThat(redis.hasKey("user-forgot-ip:1.2.3.4")).isTrue();
    }

    @Test
    void anotherIpIsUnaffected() {
        for (int i = 1; i <= 11; i++) {
            try {
                limiter.checkIp("1.2.3.4");
            } catch (TooManyRequestsException ignored) {
                // expected for the 11th
            }
        }

        limiter.checkIp("5.6.7.8");
    }

    @Test
    void ipCounterResetsAfterTheWindow() throws Exception {
        for (int i = 1; i <= 11; i++) {
            try {
                limiter.checkIp("1.2.3.4");
            } catch (TooManyRequestsException ignored) {
                // expected for the 11th
            }
        }

        Thread.sleep(2_300);

        limiter.checkIp("1.2.3.4");
    }

    @Test
    void emailIsAcquiredOnceThenCoolsDownThenAgain() throws Exception {
        assertThat(limiter.tryAcquireEmail("a@example.com")).isTrue();
        assertThat(redis.hasKey("user-forgot:a@example.com")).isTrue();
        assertThat(limiter.tryAcquireEmail("a@example.com")).isFalse();
        assertThat(limiter.tryAcquireEmail("b@example.com")).isTrue();

        Thread.sleep(1_300);

        assertThat(limiter.tryAcquireEmail("a@example.com")).isTrue();
    }

    @Test
    void redisErrorsFailClosed() {
        LettuceConnectionFactory down = templateFactory("localhost", 1);
        try {
            ForgotPasswordLimiter broken = new ForgotPasswordLimiter(new StringRedisTemplate(down), props());

            assertThatThrownBy(() -> broken.checkIp("1.2.3.4")).isInstanceOf(ServiceUnavailableException.class);
            assertThatThrownBy(() -> broken.tryAcquireEmail("a@example.com"))
                    .isInstanceOf(ServiceUnavailableException.class);
        } finally {
            down.destroy();
        }
    }
}
