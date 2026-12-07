package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.usermanagement.auth.LoginAttemptService;
import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.config.AuthProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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

/** T037: LoginAttemptService against a real Redis (Testcontainers). */
@Testcontainers
class LoginAttemptServiceTest {

    private static final Duration LOCK = Duration.ofMinutes(15);

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;
    private LoginAttemptService service;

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
        service = new LoginAttemptService(redis, new AuthProperties.Lockout(5, LOCK));
    }

    private static LettuceConnectionFactory templateFactory(String host, int port) {
        LettuceConnectionFactory f = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        f.afterPropertiesSet();
        f.start();
        return f;
    }

    /** One full failed attempt: reserve, then record the failure. */
    private Duration fail(String username) {
        Duration locked = service.acquire(username);
        return locked.isPositive() ? locked : service.recordFailure(username);
    }

    @Test
    void locksAtTheFifthFailureWithFifteenMinuteTtl() {
        for (int i = 1; i <= 4; i++) {
            assertThat(fail("admin")).as("failure %d", i).isZero();
        }
        assertThat(fail("admin")).isEqualTo(LOCK);

        assertThat(redis.hasKey("admin-login:lock:admin")).isTrue();
        assertThat(redis.getExpire("admin-login:lock:admin")).isBetween(LOCK.toSeconds() - 2, LOCK.toSeconds());
        assertThat(service.acquire("admin")).isPositive().isLessThanOrEqualTo(LOCK);
    }

    @Test
    void failCounterUsesNormalizedKeyAndExpires() {
        fail("  Admin ");

        assertThat(redis.opsForValue().get("admin-login:fail:admin")).isEqualTo("1");
        assertThat(redis.getExpire("admin-login:fail:admin")).isBetween(LOCK.toSeconds() - 2, LOCK.toSeconds());
        assertThat(service.acquire("ADMIN")).isZero();
    }

    @Test
    void unknownUsernamesAreCountedTheSameWay() {
        for (int i = 0; i < 5; i++) {
            fail("ghost-user");
        }

        assertThat(service.acquire("ghost-user")).isPositive();
    }

    @Test
    void successResetsTheCounter() {
        for (int i = 0; i < 4; i++) {
            fail("admin");
        }
        assertThat(service.acquire("admin")).isZero();
        service.recordSuccess("admin");

        assertThat(redis.hasKey("admin-login:fail:admin")).isFalse();
        for (int i = 0; i < 4; i++) {
            assertThat(fail("admin")).isZero();
        }
    }

    @Test
    void lockEndsAfterItsTtlAndCountingStartsOver() throws Exception {
        LoginAttemptService shortLock = new LoginAttemptService(redis, new AuthProperties.Lockout(2, Duration.ofSeconds(1)));
        shortLock.acquire("admin");
        shortLock.recordFailure("admin");
        shortLock.acquire("admin");
        assertThat(shortLock.recordFailure("admin")).isEqualTo(Duration.ofSeconds(1));
        assertThat(shortLock.acquire("admin")).isPositive();

        Thread.sleep(1_300);

        assertThat(shortLock.acquire("admin")).isZero();
        assertThat(redis.opsForValue().get("admin-login:fail:admin")).isEqualTo("1");
    }

    @Test
    void concurrentAttemptsCannotExceedTheLimit() throws Exception {
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Duration>> results = new ArrayList<>();
        Callable<Duration> attempt = () -> {
            start.await();
            return service.acquire("admin");
        };
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(attempt));
        }
        start.countDown();

        int allowed = 0;
        for (Future<Duration> r : results) {
            if (r.get().isZero()) {
                allowed++;
            }
        }
        pool.shutdown();

        assertThat(allowed).isEqualTo(5);
        assertThat(service.acquire("admin")).isPositive();
    }

    @Test
    void redisErrorsFailClosed() {
        LettuceConnectionFactory down = templateFactory("localhost", 1);
        try {
            LoginAttemptService broken = new LoginAttemptService(new StringRedisTemplate(down),
                    new AuthProperties.Lockout(5, LOCK));

            assertThatThrownBy(() -> broken.acquire("admin")).isInstanceOf(ServiceUnavailableException.class);
            assertThatThrownBy(() -> broken.recordFailure("admin")).isInstanceOf(ServiceUnavailableException.class);
            assertThatThrownBy(() -> broken.recordSuccess("admin")).isInstanceOf(ServiceUnavailableException.class);
        } finally {
            down.destroy();
        }
    }
}
