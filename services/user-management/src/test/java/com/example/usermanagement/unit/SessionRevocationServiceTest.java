package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.config.AuthProperties;
import com.example.usermanagement.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

/** T043: SessionRevocationService against a real Redis (Testcontainers). */
@Testcontainers
class SessionRevocationServiceTest {

    private static final AuthProperties.Jwt JWT = new AuthProperties.Jwt("x".repeat(40), Duration.ofMinutes(15),
            Duration.ofHours(24), Duration.ofSeconds(10));

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;
    private MutableClock clock;
    private SessionRevocationService service;

    @BeforeAll
    static void connect() {
        factory = factory(REDIS.getHost(), REDIS.getMappedPort(6379));
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll
    static void disconnect() {
        factory.destroy();
    }

    @BeforeEach
    void setUp() {
        redis.getRequiredConnectionFactory().getConnection().serverCommands().flushAll();
        clock = new MutableClock(Instant.now().truncatedTo(ChronoUnit.MILLIS));
        service = new SessionRevocationService(redis, JWT, clock);
    }

    private static LettuceConnectionFactory factory(String host, int port) {
        LettuceConnectionFactory f = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        f.afterPropertiesSet();
        f.start();
        return f;
    }

    @Test
    void revokedSessionIsStoredFor24Hours() {
        assertThat(service.isSessionRevoked("sid-1")).isFalse();

        service.revokeSession("sid-1");

        assertThat(service.isSessionRevoked("sid-1")).isTrue();
        assertThat(service.isSessionRevoked("sid-2")).isFalse();
        assertThat(redis.getExpire("revoked:sid:sid-1")).isBetween(Duration.ofHours(24).toSeconds() - 2,
                Duration.ofHours(24).toSeconds());
    }

    @Test
    void firstRotationClaimsTheTokenAndStoresTheRotationTime() {
        Instant refreshExpiry = clock.instant().plus(Duration.ofHours(3));

        assertThat(service.claimRotation("jti-1", refreshExpiry)).isEmpty();

        assertThat(redis.opsForValue().get("revoked:jti:jti-1")).isEqualTo(String.valueOf(clock.millis()));
        assertThat(redis.getExpire("revoked:jti:jti-1")).isBetween(Duration.ofHours(3).toSeconds() - 2,
                Duration.ofHours(3).toSeconds());
    }

    @Test
    void secondUseReturnsTheOriginalRotationTime() {
        Instant rotatedAt = clock.instant();
        Instant refreshExpiry = rotatedAt.plus(Duration.ofHours(3));
        service.claimRotation("jti-1", refreshExpiry);
        clock.advance(Duration.ofSeconds(4));

        assertThat(service.claimRotation("jti-1", refreshExpiry)).contains(rotatedAt);
        assertThat(redis.opsForValue().get("revoked:jti:jti-1")).isEqualTo(String.valueOf(rotatedAt.toEpochMilli()));
    }

    @Test
    void alreadyExpiredRefreshStillClaimsWithAMinimalTtl() {
        assertThat(service.claimRotation("jti-old", clock.instant().minusSeconds(5))).isEmpty();
        assertThat(service.claimRotation("jti-old", clock.instant().minusSeconds(5))).isPresent();
    }

    @Test
    void revokeAllSessionsStoresTheCutoffInMillisecondsFor24Hours() {
        service.revokeAllSessions(AccountRealm.USER, 7L);

        assertThat(redis.opsForValue().get("revoked:account:USER:7")).isEqualTo("ms:" + clock.millis());
        assertThat(redis.getExpire("revoked:account:USER:7")).isBetween(Duration.ofHours(24).toSeconds() - 2,
                Duration.ofHours(24).toSeconds());
    }

    @Test
    void aLaterCutoffRaisesTheStoredValueButAnEarlierOneNeverLowersIt() {
        Instant first = clock.instant();
        clock.advance(Duration.ofMillis(1500));
        service.revokeAllSessions(AccountRealm.USER, 7L);
        Instant later = clock.instant();

        new SessionRevocationService(redis, JWT, new MutableClock(first)).revokeAllSessions(AccountRealm.USER, 7L);
        assertThat(redis.opsForValue().get("revoked:account:USER:7")).isEqualTo("ms:" + later.toEpochMilli());

        clock.advance(Duration.ofMillis(250));
        service.revokeAllSessions(AccountRealm.USER, 7L);
        assertThat(redis.opsForValue().get("revoked:account:USER:7")).isEqualTo("ms:" + clock.millis());
    }

    @Test
    void loginStartedAtOrBeforeTheCutoffMillisecondIsSuperseded() {
        Instant cutoff = clock.instant();
        assertThat(service.startedAtOrBeforeCutoff(AccountRealm.USER, 7L, cutoff.minusSeconds(5))).isFalse();

        service.revokeAllSessions(AccountRealm.USER, 7L);

        assertThat(service.startedAtOrBeforeCutoff(AccountRealm.USER, 7L, cutoff.minusMillis(400))).isTrue();
        assertThat(service.startedAtOrBeforeCutoff(AccountRealm.USER, 7L, cutoff)).isTrue();
        assertThat(service.startedAtOrBeforeCutoff(AccountRealm.USER, 7L, cutoff.plusMillis(1))).isFalse();
        assertThat(service.startedAtOrBeforeCutoff(AccountRealm.ADMIN, 7L, cutoff)).isFalse();
    }

    @Test
    void legacySecondsCutoffIsStillReadAsTheWholeSecond() {
        long second = clock.instant().getEpochSecond();
        redis.opsForValue().set("revoked:account:USER:7", String.valueOf(second));

        assertThat(service.isRevokedByCutoff(AccountRealm.USER, 7L, Instant.ofEpochSecond(second))).isTrue();
        assertThat(service.isRevokedByCutoff(AccountRealm.USER, 7L, Instant.ofEpochSecond(second + 1))).isFalse();
        assertThat(service.startedAtOrBeforeCutoff(AccountRealm.USER, 7L, Instant.ofEpochMilli(second * 1000 + 999)))
                .isTrue();
        assertThat(service.startedAtOrBeforeCutoff(AccountRealm.USER, 7L, Instant.ofEpochSecond(second + 1)))
                .isFalse();

        // A cut-off in the same second does not lower the legacy value; one in a later second replaces it.
        service.revokeAllSessions(AccountRealm.USER, 7L);
        assertThat(redis.opsForValue().get("revoked:account:USER:7")).isEqualTo(String.valueOf(second));
        clock.advance(Duration.ofSeconds(1));
        service.revokeAllSessions(AccountRealm.USER, 7L);
        assertThat(redis.opsForValue().get("revoked:account:USER:7")).isEqualTo("ms:" + clock.millis());
    }

    @Test
    void unreadableCutoffFailsClosed() {
        redis.opsForValue().set("revoked:account:USER:7", "garbage");

        assertThat(service.isRevokedByCutoff(AccountRealm.USER, 7L, clock.instant().plusSeconds(60))).isTrue();
        assertThat(service.startedAtOrBeforeCutoff(AccountRealm.USER, 7L, clock.instant().plusSeconds(60))).isTrue();
    }

    @Test
    void cutoffRevokesTokensIssuedAtOrBeforeItOnly() {
        Instant now = clock.instant();
        service.revokeAllSessions(AccountRealm.USER, 7L);

        assertThat(service.isRevokedByCutoff(AccountRealm.USER, 7L, now.minusSeconds(60))).isTrue();
        assertThat(service.isRevokedByCutoff(AccountRealm.USER, 7L, Instant.ofEpochSecond(now.getEpochSecond())))
                .isTrue();
        assertThat(service.isRevokedByCutoff(AccountRealm.USER, 7L, now.plusSeconds(2))).isFalse();
    }

    @Test
    void noCutoffMeansNotRevokedAndOtherRealmOrAccountIsUnaffected() {
        Instant now = clock.instant();
        assertThat(service.isRevokedByCutoff(AccountRealm.USER, 7L, now.minusSeconds(60))).isFalse();

        service.revokeAllSessions(AccountRealm.USER, 7L);

        assertThat(service.isRevokedByCutoff(AccountRealm.ADMIN, 7L, now.minusSeconds(60))).isFalse();
        assertThat(service.isRevokedByCutoff(AccountRealm.USER, 8L, now.minusSeconds(60))).isFalse();
    }

    @Test
    void cutoffRedisErrorsFailClosed() {
        LettuceConnectionFactory down = factory("localhost", 1);
        try {
            SessionRevocationService broken = new SessionRevocationService(new StringRedisTemplate(down), JWT, clock);

            assertThatThrownBy(() -> broken.revokeAllSessions(AccountRealm.USER, 1L))
                    .isInstanceOf(ServiceUnavailableException.class);
            assertThatThrownBy(() -> broken.isRevokedByCutoff(AccountRealm.USER, 1L, clock.instant()))
                    .isInstanceOf(ServiceUnavailableException.class);
            assertThatThrownBy(() -> broken.startedAtOrBeforeCutoff(AccountRealm.USER, 1L, clock.instant()))
                    .isInstanceOf(ServiceUnavailableException.class);
        } finally {
            down.destroy();
        }
    }

    @Test
    void redisErrorsFailClosed() {
        LettuceConnectionFactory down = factory("localhost", 1);
        try {
            SessionRevocationService broken = new SessionRevocationService(new StringRedisTemplate(down), JWT, clock);

            assertThatThrownBy(() -> broken.isSessionRevoked("sid")).isInstanceOf(ServiceUnavailableException.class);
            assertThatThrownBy(() -> broken.revokeSession("sid")).isInstanceOf(ServiceUnavailableException.class);
            assertThatThrownBy(() -> broken.claimRotation("jti", clock.instant().plusSeconds(60)))
                    .isInstanceOf(ServiceUnavailableException.class);
        } finally {
            down.destroy();
        }
    }
}
