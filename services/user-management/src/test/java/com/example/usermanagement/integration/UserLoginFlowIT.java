package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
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
 * T024 (002): users seeded in the legacy users table (data-model.md users.*) -> POST /portal/login ->
 * GET /portal/me, on Testcontainers only.
 */
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = "auth.jwt.secret=integration-test-secret-longer-than-32-bytes")
class UserLoginFlowIT {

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
        jdbc.update("DELETE FROM auth_audit_events");
        redis.getRequiredConnectionFactory().getConnection().serverCommands().flushAll();
        insert("alice", "Alice-Pass-1", "Alice", "ACTIVE");
        insert("pending", "Pending-Pass-1", "Pending", "INACTIVE");
        insert("nostatus", "NoStatus-Pass-1", null, null);
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, status) "
                + "VALUES (NOW(6), NOW(6), 'nopass', NULL, 'ACTIVE')");
    }

    private void insert(String username, String password, String name, String status) {
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, name, status) "
                + "VALUES (NOW(6), NOW(6), ?, ?, ?, ?)", username, encoder.encode(password), name, status);
    }

    private ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/portal/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    @Test
    void activeUserSignsInAndReadsProfile() throws Exception {
        String body = login("alice", "Alice-Pass-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("alice"))
                .andExpect(jsonPath("$.user.role").value("USER"))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("user_refresh=")))
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.accessToken");

        mvc.perform(get("/portal/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("alice"))
                .andExpect(jsonPath("$.name").value("Alice"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password").doesNotExist());

        assertThat(jdbc.queryForList("SELECT CONCAT(event_type, '|', account_type) FROM auth_audit_events",
                String.class)).containsExactly("LOGIN_SUCCESS|USER");
    }

    @Test
    void usernameIgnoresCaseAndSurroundingSpaces() throws Exception {
        login(" ALICE ", "Alice-Pass-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("alice"));
    }

    @Test
    void inactiveUserWithCorrectPasswordIsToldNotActivated() throws Exception {
        login("pending", "Pending-Pass-1")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Tài khoản chưa được kích hoạt"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        // NULL status counts as not activated as well (data-model.md users.status).
        login("nostatus", "NoStatus-Pass-1").andExpect(status().isForbidden());

        assertThat(jdbc.queryForList("SELECT CONCAT(event_type, '|', account_type) FROM auth_audit_events",
                String.class)).containsOnly("LOGIN_INACTIVE|USER");
    }

    @Test
    void inactiveUserWithWrongPasswordGetsTheGenericError() throws Exception {
        String generic = login("ghost", "whatever").andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        login("pending", "wrong")
                .andExpect(status().isUnauthorized())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).isEqualTo(generic));
        login("nopass", "anything").andExpect(status().isUnauthorized());
        login("alice", "wrong").andExpect(status().isUnauthorized());
    }

    @Test
    void adminAccountsCannotSignInToThePortal() throws Exception {
        jdbc.update("INSERT INTO admins (username, password, active) VALUES ('boss', ?, TRUE)",
                encoder.encode("Boss-Pass-1"));

        login("boss", "Boss-Pass-1").andExpect(status().isUnauthorized());
    }
}
