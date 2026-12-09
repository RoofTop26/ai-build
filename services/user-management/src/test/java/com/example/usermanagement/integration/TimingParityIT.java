package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.usermanagement.mail.MailSender;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * T056 / SC-002: an unknown username and a wrong password take about the same time, so response time does not
 * reveal whether an account exists. Lockout counters are cleared between attempts so every attempt reaches the
 * password check. 002 T049: the same holds on /portal/login, including an inactive user with a wrong password.
 */
@Testcontainers
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "auth.jwt.secret=integration-test-secret-longer-than-32-bytes",
        "auth.bootstrap.username=itadmin",
        "auth.bootstrap.password=It-Pass-123",
        "password-reset.ip-max-requests=100000"})
class TimingParityIT {

    private static final int WARMUP = 5;
    private static final int SAMPLES = 25;

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @MockitoBean
    MailSender mailSender;

    @Autowired
    MockMvc mvc;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder encoder;

    @Test
    void unknownUsernameAndWrongPasswordTakeSimilarTime() throws Exception {
        for (int i = 0; i < WARMUP; i++) {
            attempt("itadmin");
            attempt("ghost-" + i);
        }
        List<Long> wrongPassword = new ArrayList<>();
        List<Long> unknownUser = new ArrayList<>();
        // Interleave so drift in machine load affects both series alike.
        for (int i = 0; i < SAMPLES; i++) {
            wrongPassword.add(attempt("itadmin"));
            unknownUser.add(attempt("nobody-" + i));
        }

        long a = median(wrongPassword);
        long b = median(unknownUser);
        long tolerance = Math.max(25_000_000L, Math.max(a, b) * 3 / 10); // 25 ms or 30 %
        assertThat(Math.abs(a - b))
                .as("median wrong-password %d ms vs unknown-user %d ms", a / 1_000_000, b / 1_000_000)
                .isLessThanOrEqualTo(tolerance);
    }

    /** 002 SC-002 / analyze A1: the medians differ by less than 50 ms. */
    @Test
    void portalUnknownWrongPasswordAndInactiveTakeSimilarTime() throws Exception {
        jdbc.update("DELETE FROM users");
        String hash = encoder.encode("Right-Pass-1");
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, name, status) "
                + "VALUES (NOW(6), NOW(6), 'alice', ?, 'Alice', 'ACTIVE')", hash);
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, name, status) "
                + "VALUES (NOW(6), NOW(6), 'pending', ?, 'Pending', 'INACTIVE')", hash);

        for (int i = 0; i < WARMUP; i++) {
            attempt("/portal/login", "alice");
            attempt("/portal/login", "pending");
            attempt("/portal/login", "ghost-" + i);
        }
        List<Long> wrongPassword = new ArrayList<>();
        List<Long> inactive = new ArrayList<>();
        List<Long> unknownUser = new ArrayList<>();
        for (int i = 0; i < SAMPLES; i++) {
            wrongPassword.add(attempt("/portal/login", "alice"));
            inactive.add(attempt("/portal/login", "pending"));
            unknownUser.add(attempt("/portal/login", "nobody-" + i));
        }

        long a = median(wrongPassword);
        long b = median(inactive);
        long c = median(unknownUser);
        long spread = Math.max(a, Math.max(b, c)) - Math.min(a, Math.min(b, c));
        assertThat(spread)
                .as("median wrong-password %d ms, inactive %d ms, unknown %d ms",
                        a / 1_000_000, b / 1_000_000, c / 1_000_000)
                .isLessThan(50_000_000L);
    }

    /** 003 SC: forgot-password answers a registered and an unregistered email in about the same time. */
    @Test
    void forgotPasswordForKnownAndUnknownEmailTakeSimilarTime() throws Exception {
        int warmup = 5;
        int samples = 30;
        jdbc.update("DELETE FROM users");
        // A fresh email per request keeps the per-email cooldown out of the measurement.
        for (int i = 0; i < warmup + samples; i++) {
            jdbc.update("INSERT INTO users (created_at, updated_at, username, password, name, status, email, "
                    + "email_verified) VALUES (NOW(6), NOW(6), ?, 'x', 'Known', 'ACTIVE', ?, 1)",
                    "known" + i, "known" + i + "@example.com");
        }
        for (int i = 0; i < warmup; i++) {
            forgot("known" + i + "@example.com");
            forgot("warm-unknown" + i + "@example.com");
        }
        List<Long> known = new ArrayList<>();
        List<Long> unknown = new ArrayList<>();
        for (int i = warmup; i < warmup + samples; i++) {
            known.add(forgot("known" + i + "@example.com"));
            unknown.add(forgot("unknown" + i + "@example.com"));
        }

        long a = median(known);
        long b = median(unknown);
        assertThat(Math.abs(a - b))
                .as("median known %d ms vs unknown %d ms", a / 1_000_000, b / 1_000_000)
                .isLessThan(50_000_000L);
    }

    private long forgot(String email) throws Exception {
        long start = System.nanoTime();
        int status = mvc.perform(post("/portal/forgot-password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andReturn().getResponse().getStatus();
        long elapsed = System.nanoTime() - start;
        assertThat(status).isEqualTo(202);
        return elapsed;
    }

    private long attempt(String username) throws Exception {
        return attempt("/admin/login", username);
    }

    private long attempt(String path, String username) throws Exception {
        clearLockout();
        long start = System.nanoTime();
        int status = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"Wrong-Pass-1\"}"))
                .andReturn().getResponse().getStatus();
        long elapsed = System.nanoTime() - start;
        assertThat(status).isEqualTo(401);
        return elapsed;
    }

    private void clearLockout() {
        for (String prefix : List.of("admin-login:*", "user-login:*")) {
            Set<String> keys = redis.keys(prefix);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
    }

    private static long median(List<Long> values) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }
}
