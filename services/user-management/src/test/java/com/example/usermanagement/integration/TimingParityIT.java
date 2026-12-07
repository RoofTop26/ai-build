package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * T056 / SC-002: an unknown username and a wrong password take about the same time, so response time does not
 * reveal whether an account exists. Lockout counters are cleared between attempts so every attempt reaches the
 * password check.
 */
@Testcontainers
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "auth.jwt.secret=integration-test-secret-longer-than-32-bytes",
        "auth.bootstrap.username=itadmin",
        "auth.bootstrap.password=It-Pass-123"})
class TimingParityIT {

    private static final int WARMUP = 5;
    private static final int SAMPLES = 25;

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired
    MockMvc mvc;

    @Autowired
    StringRedisTemplate redis;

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

    private long attempt(String username) throws Exception {
        clearLockout();
        long start = System.nanoTime();
        int status = mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"Wrong-Pass-1\"}"))
                .andReturn().getResponse().getStatus();
        long elapsed = System.nanoTime() - start;
        assertThat(status).isEqualTo(401);
        return elapsed;
    }

    private void clearLockout() {
        Set<String> keys = redis.keys("admin-login:*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    private static long median(List<Long> values) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }
}
