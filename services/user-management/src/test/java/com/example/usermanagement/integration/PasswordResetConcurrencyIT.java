package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.usermanagement.auth.PasswordFingerprint;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.mail.MailSender;
import com.example.usermanagement.passwordreset.InvalidResetTokenException;
import com.example.usermanagement.passwordreset.PasswordResetService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** Single use of a reset token holds when two requests with the same token race. */
@Testcontainers
@SpringBootTest(properties = "auth.jwt.secret=integration-test-secret-longer-than-32-bytes")
class PasswordResetConcurrencyIT {

    private static final int ROUNDS = 8;

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @MockitoBean
    MailSender mailSender;

    @Autowired
    PasswordResetService service;

    @Autowired
    TokenService tokens;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder encoder;

    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM users");
        jdbc.update("DELETE FROM auth_audit_events");
        redis.getRequiredConnectionFactory().getConnection().serverCommands().flushAll();
    }

    @Test
    void sameTokenSucceedsExactlyOnceWhenUsedConcurrently() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < ROUNDS; round++) {
                String username = "racer" + round;
                String hash = encoder.encode("Old-Pass-" + round);
                jdbc.update("INSERT INTO users (created_at, updated_at, username, password, status, email) "
                        + "VALUES (NOW(6), NOW(6), ?, ?, 'ACTIVE', ?)", username, hash, username + "@example.com");
                long id = jdbc.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, username);
                String token = tokens.issueReset(id, PasswordFingerprint.of(hash)).value();

                CountDownLatch gate = new CountDownLatch(1);
                List<Future<Boolean>> results = new ArrayList<>();
                for (int t = 0; t < 2; t++) {
                    String newPassword = "New-Pass-" + round + "-" + t;
                    Callable<Boolean> call = () -> {
                        gate.await();
                        try {
                            service.resetPassword(token, newPassword, "1.2.3.4");
                            return true;
                        } catch (InvalidResetTokenException e) {
                            return false;
                        }
                    };
                    results.add(pool.submit(call));
                }
                gate.countDown();

                int successes = 0;
                for (Future<Boolean> f : results) {
                    if (f.get()) {
                        successes++;
                    }
                }
                assertThat(successes).as("round %d", round).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
