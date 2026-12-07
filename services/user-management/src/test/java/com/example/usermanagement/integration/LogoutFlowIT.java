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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** T051: POST /admin/logout revokes only the current session. */
@Testcontainers
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "auth.jwt.secret=integration-test-secret-longer-than-32-bytes",
        "auth.bootstrap.username=itadmin",
        "auth.bootstrap.password=It-Pass-123"})
class LogoutFlowIT {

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

    private AuthFlow flow;

    @BeforeEach
    void setUp() {
        flow = new AuthFlow(mvc);
    }

    @Test
    void logoutEndsThisSessionAndClearsTheCookie() throws Exception {
        Session session = flow.login("itadmin", "It-Pass-123");

        flow.logout(session.accessToken(), session.refreshToken())
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge(AuthFlow.COOKIE, 0))
                .andExpect(cookie().path(AuthFlow.COOKIE, "/admin"));

        flow.me(session.accessToken()).andExpect(status().isUnauthorized());
        flow.refresh(session.refreshToken()).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForList("SELECT event_type FROM auth_audit_events", String.class)).contains("LOGOUT");
    }

    @Test
    void otherSessionsStaySignedIn() throws Exception {
        Session laptop = flow.login("itadmin", "It-Pass-123");
        Session phone = flow.login("itadmin", "It-Pass-123");

        flow.logout(laptop.accessToken(), laptop.refreshToken()).andExpect(status().isNoContent());

        flow.me(phone.accessToken()).andExpect(status().isOk());
        flow.refresh(phone.refreshToken()).andExpect(status().isOk());
    }

    @Test
    void secondLogoutWithTheSameTokenIs401() throws Exception {
        Session session = flow.login("itadmin", "It-Pass-123");
        flow.logout(session.accessToken(), null).andExpect(status().isNoContent());

        flow.logout(session.accessToken(), null).andExpect(status().isUnauthorized());
    }

    @Test
    void unauthenticatedLogoutIs401() throws Exception {
        mvc.perform(post("/admin/logout")).andExpect(status().isUnauthorized());
    }
}
