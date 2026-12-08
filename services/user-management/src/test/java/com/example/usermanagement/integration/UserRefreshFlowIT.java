package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.support.AuthFlow;
import com.example.usermanagement.support.AuthFlow.Session;
import com.example.usermanagement.support.MutableClock;
import com.example.usermanagement.support.MutableClockConfig;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** T040 (002): POST /portal/refresh (rotation, header, grace window, inactive user, realm isolation, 24 h cap). */
@Testcontainers
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Import(MutableClockConfig.class)
@SpringBootTest(properties = {
        "auth.jwt.secret=integration-test-secret-longer-than-32-bytes",
        "auth.bootstrap.username=itadmin",
        "auth.bootstrap.password=It-Pass-123"})
class UserRefreshFlowIT {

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
    MutableClock clock;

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
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, name, status) "
                + "VALUES (NOW(6), NOW(6), 'alice', ?, 'Alice', 'ACTIVE')", encoder.encode("Alice-Pass-1"));
    }

    private Session login() throws Exception {
        return user.login("alice", "Alice-Pass-1");
    }

    private List<String> audit() {
        return jdbc.queryForList("SELECT CONCAT(event_type, '|', account_type) FROM auth_audit_events "
                + "WHERE event_type LIKE 'REFRESH%'", String.class);
    }

    @Test
    void rotatesTheCookieAndIssuesAWorkingAccessToken() throws Exception {
        Session first = login();
        clock.advance(Duration.ofMinutes(5));

        MockHttpServletResponse response = user.refresh(first.refreshToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.user.username").value("alice"))
                .andExpect(jsonPath("$.user.role").value("USER"))
                .andExpect(cookie().httpOnly(COOKIE, true))
                .andExpect(cookie().secure(COOKIE, true))
                .andExpect(cookie().path(COOKIE, "/portal"))
                .andReturn().getResponse();
        Session second = user.sessionOf(response);

        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        user.me(second.accessToken()).andExpect(status().isOk());
    }

    @Test
    void requiresTheUserPortalHeader() throws Exception {
        Session session = login();

        mvc.perform(post("/portal/refresh").cookie(new Cookie(COOKIE, session.refreshToken())))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/portal/refresh").header("X-Requested-With", "admin-portal")
                        .cookie(new Cookie(COOKIE, session.refreshToken())))
                .andExpect(status().isUnauthorized());

        // The refused requests did not consume the token.
        user.refresh(session.refreshToken()).andExpect(status().isOk());
    }

    @Test
    void reuseInsideTheGraceWindowIsRefusedButKeepsTheSession() throws Exception {
        Session first = login();
        Session second = user.sessionOf(user.refresh(first.refreshToken()).andReturn().getResponse());
        clock.advance(Duration.ofSeconds(9));

        user.refresh(first.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Set-Cookie"));

        user.refresh(second.refreshToken()).andExpect(status().isOk());
        assertThat(audit()).containsExactly("REFRESH_FAILURE|USER");
    }

    @Test
    void reuseOutsideTheGraceWindowRevokesTheWholeSession() throws Exception {
        Session first = login();
        Session second = user.sessionOf(user.refresh(first.refreshToken()).andReturn().getResponse());
        clock.advance(Duration.ofSeconds(11));

        user.refresh(first.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().maxAge(COOKIE, 0));

        user.refresh(second.refreshToken()).andExpect(status().isUnauthorized());
        user.me(second.accessToken()).andExpect(status().isUnauthorized());
        assertThat(audit()).contains("REFRESH_REUSE|USER").allMatch(row -> row.endsWith("|USER"));
    }

    @Test
    void deactivatedUserCannotRenewAndTheSessionIsRevoked() throws Exception {
        Session session = login();
        jdbc.update("UPDATE users SET status = 'INACTIVE' WHERE username = 'alice'");

        user.refresh(session.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().maxAge(COOKIE, 0));

        // Reactivating does not bring the revoked session back.
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE username = 'alice'");
        user.refresh(session.refreshToken()).andExpect(status().isUnauthorized());
        assertThat(audit()).isNotEmpty().containsOnly("REFRESH_FAILURE|USER");
    }

    @Test
    void adminRefreshTokenIsRefusedByThePortal() throws Exception {
        Session adminSession = admin.login("itadmin", "It-Pass-123");

        user.refresh(adminSession.refreshToken()).andExpect(status().isUnauthorized());

        // The admin session is untouched.
        admin.refresh(adminSession.refreshToken()).andExpect(status().isOk());
        assertThat(audit()).contains("REFRESH_FAILURE|USER");
    }

    @Test
    void userRefreshTokenIsRefusedByTheAdminPortal() throws Exception {
        Session session = login();

        admin.refresh(session.refreshToken()).andExpect(status().isUnauthorized());

        user.refresh(session.refreshToken()).andExpect(status().isOk());
    }

    @Test
    void sessionEndsAtTheAbsolute24HourCap() throws Exception {
        Session session = login();
        clock.advance(Duration.ofHours(24).plusSeconds(1));

        user.refresh(session.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().maxAge(COOKIE, 0));
        assertThat(audit()).containsExactly("REFRESH_FAILURE|USER");
    }
}
