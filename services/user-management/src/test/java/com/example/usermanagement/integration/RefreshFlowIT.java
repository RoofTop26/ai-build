package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.support.AuthFlow;
import com.example.usermanagement.support.AuthFlow.Session;
import com.example.usermanagement.support.MutableClock;
import com.example.usermanagement.support.MutableClockConfig;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** T044: POST /admin/refresh (rotation, reuse grace window, revocation, absolute cap, fail closed). */
@Testcontainers
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Import(MutableClockConfig.class)
@SpringBootTest(properties = {
        "auth.jwt.secret=integration-test-secret-longer-than-32-bytes",
        "auth.bootstrap.username=itadmin",
        "auth.bootstrap.password=It-Pass-123"})
class RefreshFlowIT {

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

    @MockitoSpyBean
    SessionRevocationService revocations;

    private AuthFlow flow;

    @BeforeEach
    void setUp() {
        flow = new AuthFlow(mvc);
        Mockito.reset(revocations);
    }

    private Session login() throws Exception {
        return flow.login("itadmin", "It-Pass-123");
    }

    @Test
    void rotatesTheCookieAndIssuesAWorkingAccessToken() throws Exception {
        Session first = login();
        clock.advance(Duration.ofMinutes(5));

        MockHttpServletResponse response = flow.refresh(first.refreshToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.admin.username").value("itadmin"))
                .andExpect(cookie().httpOnly(AuthFlow.COOKIE, true))
                .andExpect(cookie().secure(AuthFlow.COOKIE, true))
                .andExpect(cookie().path(AuthFlow.COOKIE, "/admin"))
                .andReturn().getResponse();
        Session second = AuthFlow.session(response);

        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        flow.me(second.accessToken()).andExpect(status().isOk());
    }

    @Test
    void requiresTheCustomHeader() throws Exception {
        Session session = login();

        mvc.perform(post("/admin/refresh").cookie(new Cookie(AuthFlow.COOKIE, session.refreshToken())))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/refresh").header("X-Requested-With", "XMLHttpRequest")
                        .cookie(new Cookie(AuthFlow.COOKIE, session.refreshToken())))
                .andExpect(status().isUnauthorized());

        // The refused requests did not consume the token.
        flow.refresh(session.refreshToken()).andExpect(status().isOk());
    }

    @Test
    void requiresTheCookie() throws Exception {
        mvc.perform(post("/admin/refresh").header("X-Requested-With", "admin-portal"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").isString());
    }

    @Test
    void reuseInsideTheGraceWindowIsRefusedButKeepsTheSession() throws Exception {
        Session first = login();
        Session second = AuthFlow.session(flow.refresh(first.refreshToken()).andReturn().getResponse());
        clock.advance(Duration.ofSeconds(9));

        flow.refresh(first.refreshToken())
                .andExpect(status().isUnauthorized())
                // Must not clear the cookie: the browser already holds the rotated one.
                .andExpect(header().doesNotExist("Set-Cookie"));

        flow.me(second.accessToken()).andExpect(status().isOk());
        flow.refresh(second.refreshToken()).andExpect(status().isOk());
    }

    @Test
    void reuseOutsideTheGraceWindowRevokesTheWholeSession() throws Exception {
        Session first = login();
        Session second = AuthFlow.session(flow.refresh(first.refreshToken()).andReturn().getResponse());
        clock.advance(Duration.ofSeconds(11));

        flow.refresh(first.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().maxAge(AuthFlow.COOKIE, 0));

        flow.refresh(second.refreshToken()).andExpect(status().isUnauthorized());
        flow.me(second.accessToken()).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForList("SELECT event_type FROM auth_audit_events", String.class))
                .contains("REFRESH_REUSE");
    }

    @Test
    void expiredRefreshTokenIsRefusedAndCookieCleared() throws Exception {
        Session session = login();
        clock.advance(Duration.ofHours(24).plusSeconds(1));

        flow.refresh(session.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().maxAge(AuthFlow.COOKIE, 0));
        assertThat(jdbc.queryForList("SELECT event_type FROM auth_audit_events", String.class))
                .contains("REFRESH_FAILURE");
    }

    @Test
    void accessTokenInTheCookieIsRefused() throws Exception {
        Session session = login();

        flow.refresh(session.accessToken())
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().maxAge(AuthFlow.COOKIE, 0));
    }

    @Test
    void revokedSessionCannotRefresh() throws Exception {
        Session session = login();
        String sid = com.jayway.jsonpath.JsonPath.parse(new String(java.util.Base64.getUrlDecoder()
                .decode(session.refreshToken().split("\\.")[1]))).read("$.sid");
        revocations.revokeSession(sid);

        flow.refresh(session.refreshToken())
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().maxAge(AuthFlow.COOKIE, 0));
    }

    @Test
    void rotationDoesNotExtendTheAbsoluteCap() throws Exception {
        Session session = login();
        clock.advance(Duration.ofHours(20));

        MockHttpServletResponse response = flow.refresh(session.refreshToken())
                .andExpect(status().isOk()).andReturn().getResponse();

        Cookie rotated = response.getCookie(AuthFlow.COOKIE);
        assertThat(rotated.getMaxAge()).isBetween((int) Duration.ofHours(4).toSeconds() - 2,
                (int) Duration.ofHours(4).toSeconds());
    }

    @Test
    void redisDownFailsClosedWith503() throws Exception {
        Session session = login();
        doThrow(new ServiceUnavailableException()).when(revocations).claimRotation(anyString(), Mockito.any());

        flow.refresh(session.refreshToken())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(header().doesNotExist("Set-Cookie"));
    }
}
