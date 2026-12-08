package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.support.AuthFlow;
import com.example.usermanagement.support.AuthFlow.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** T045 (002): POST /portal/logout revokes only the current user session. */
@Testcontainers
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "auth.jwt.secret=integration-test-secret-longer-than-32-bytes",
        "auth.bootstrap.username=shared",
        "auth.bootstrap.password=Admin-Pass-1"})
class UserLogoutFlowIT {

    private static final String COOKIE = "user_refresh";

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

    private AuthFlow user;
    private AuthFlow admin;

    @BeforeEach
    void setUp() {
        user = AuthFlow.user(mvc);
        admin = new AuthFlow(mvc);
        jdbc.update("DELETE FROM users");
        jdbc.update("DELETE FROM auth_audit_events");
        // The same person also has an admin account named "shared" (dev bootstrap).
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, name, status) "
                + "VALUES (NOW(6), NOW(6), 'shared', ?, 'Shared', 'ACTIVE')", encoder.encode("User-Pass-1"));
    }

    private Session login() throws Exception {
        return user.login("shared", "User-Pass-1");
    }

    @Test
    void logoutEndsThisSessionAndClearsTheCookie() throws Exception {
        Session session = login();

        user.logout(session.accessToken(), session.refreshToken())
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge(COOKIE, 0))
                .andExpect(cookie().path(COOKIE, "/portal"));

        user.me(session.accessToken()).andExpect(status().isUnauthorized());
        user.refresh(session.refreshToken()).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForList("SELECT CONCAT(event_type, '|', account_type) FROM auth_audit_events "
                + "WHERE event_type = 'LOGOUT'", String.class)).containsExactly("LOGOUT|USER");
    }

    @Test
    void otherUserSessionsStaySignedIn() throws Exception {
        Session laptop = login();
        Session phone = login();

        user.logout(laptop.accessToken(), laptop.refreshToken()).andExpect(status().isNoContent());

        user.me(phone.accessToken()).andExpect(status().isOk());
        user.refresh(phone.refreshToken()).andExpect(status().isOk());
    }

    @Test
    void theAdminSessionOfTheSamePersonStaysSignedIn() throws Exception {
        Session adminSession = admin.login("shared", "Admin-Pass-1");
        Session session = login();

        user.logout(session.accessToken(), session.refreshToken()).andExpect(status().isNoContent());

        admin.me(adminSession.accessToken()).andExpect(status().isOk());
        admin.refresh(adminSession.refreshToken()).andExpect(status().isOk());
    }

    @Test
    void adminTokenIsForbidden() throws Exception {
        Session adminSession = admin.login("shared", "Admin-Pass-1");

        mvc.perform(post("/portal/logout").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminSession.accessToken()))
                .andExpect(status().isForbidden());
        admin.me(adminSession.accessToken()).andExpect(status().isOk());
    }

    @Test
    void unauthenticatedLogoutIs401() throws Exception {
        mvc.perform(post("/portal/logout")).andExpect(status().isUnauthorized());
    }
}
