package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.support.AuthFlow;
import com.example.usermanagement.support.AuthFlow.Session;
import com.example.usermanagement.support.MutableClock;
import com.example.usermanagement.support.MutableClockConfig;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** T047 / SC-004: an active admin is never forced to sign in again within a working day; the 24 h cap holds. */
@Testcontainers
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Import(MutableClockConfig.class)
@SpringBootTest(properties = {
        "auth.jwt.secret=integration-test-secret-longer-than-32-bytes",
        "auth.bootstrap.username=itadmin",
        "auth.bootstrap.password=It-Pass-123"})
class SessionLifetimeIT {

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

    @Test
    void eightHoursOfActivityNeedNoNewSignIn() throws Exception {
        AuthFlow flow = new AuthFlow(mvc);
        Session session = flow.login("itadmin", "It-Pass-123");
        Duration step = Duration.ofMinutes(14);
        int forcedLogins = 0;

        for (Duration elapsed = Duration.ZERO; elapsed.compareTo(Duration.ofHours(8)) < 0; elapsed = elapsed.plus(step)) {
            clock.advance(step);
            var response = flow.refresh(session.refreshToken()).andReturn().getResponse();
            if (response.getStatus() != 200) {
                forcedLogins++;
                session = flow.login("itadmin", "It-Pass-123");
                continue;
            }
            session = AuthFlow.session(response);
            flow.me(session.accessToken()).andExpect(status().isOk());
        }

        assertThat(forcedLogins).isZero();
    }

    @Test
    void sessionEndsAtTheAbsolute24HourCapEvenWhenRenewed() throws Exception {
        AuthFlow flow = new AuthFlow(mvc);
        Session session = flow.login("itadmin", "It-Pass-123");

        clock.advance(Duration.ofHours(23).plusMinutes(50));
        session = AuthFlow.session(flow.refresh(session.refreshToken()).andExpect(status().isOk())
                .andReturn().getResponse());
        clock.advance(Duration.ofMinutes(11));

        flow.refresh(session.refreshToken()).andExpect(status().isUnauthorized());
        flow.me(session.accessToken()).andExpect(status().isUnauthorized());
    }

    @Test
    void idleBeyondAccessExpiryNeedsARefreshButNotALogin() throws Exception {
        AuthFlow flow = new AuthFlow(mvc);
        Session session = flow.login("itadmin", "It-Pass-123");

        clock.advance(Duration.ofHours(2));

        flow.me(session.accessToken()).andExpect(status().isUnauthorized());
        flow.refresh(session.refreshToken()).andExpect(status().isOk());
    }
}
