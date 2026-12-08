package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * T036 (002): the portals lock independently. The same username exists in admins and users; locking one portal
 * leaves the other working, on Testcontainers only.
 */
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = "auth.jwt.secret=integration-test-secret-longer-than-32-bytes")
class UserLockoutIT {

    private static final String LOCKED = "Bạn đã đăng nhập sai quá nhiều lần. Vui lòng thử lại sau 15 phút";

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder encoder;

    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM users");
        jdbc.update("DELETE FROM admins");
        jdbc.update("DELETE FROM auth_audit_events");
        redis.getRequiredConnectionFactory().getConnection().serverCommands().flushAll();
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, name, status) "
                + "VALUES (NOW(6), NOW(6), 'shared', ?, 'Shared', 'ACTIVE')", encoder.encode("User-Pass-1"));
        jdbc.update("INSERT INTO admins (username, password, active) VALUES ('shared', ?, TRUE)",
                encoder.encode("Admin-Pass-1"));
    }

    private ResultActions login(String path, String username, String password) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    private void failFiveTimes(String path) throws Exception {
        for (int i = 0; i < 5; i++) {
            login(path, "shared", "wrong").andExpect(status().isUnauthorized());
        }
    }

    private java.util.List<String> lockedAudit() {
        return jdbc.queryForList("SELECT account_type FROM auth_audit_events WHERE event_type = 'LOCKED'",
                String.class);
    }

    @Test
    void lockingThePortalLeavesTheAdminLoginWorking() throws Exception {
        failFiveTimes("/portal/login");

        login("/portal/login", "shared", "User-Pass-1")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error").value(LOCKED))
                .andExpect(header().doesNotExist("Set-Cookie"));
        login("/admin/login", "shared", "Admin-Pass-1").andExpect(status().isOk());

        assertThat(lockedAudit()).isNotEmpty().containsOnly("USER");
    }

    @Test
    void lockingTheAdminLoginLeavesThePortalWorking() throws Exception {
        failFiveTimes("/admin/login");

        login("/admin/login", "shared", "Admin-Pass-1").andExpect(status().isTooManyRequests());
        login("/portal/login", "shared", "User-Pass-1").andExpect(status().isOk());

        assertThat(lockedAudit()).isNotEmpty().containsOnly("ADMIN");
    }

    @Test
    void unknownPortalUsernameLocksTheSameWay() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("/portal/login", "nobody", "wrong").andExpect(status().isUnauthorized());
        }

        login("/portal/login", "nobody", "wrong")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value(LOCKED));
    }
}
