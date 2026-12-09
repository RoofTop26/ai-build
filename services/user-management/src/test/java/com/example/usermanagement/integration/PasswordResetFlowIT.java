package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.mail.MailMessage;
import com.example.usermanagement.mail.MailSender;
import com.example.usermanagement.support.AuthFlow;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** Forgot password -> mailed link -> reset -> sign in, against MySQL and Redis containers and a faked mailer. */
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "auth.jwt.secret=integration-test-secret-longer-than-32-bytes",
        "mailgun.portal-url=http://portal.test",
        "password-reset.email-cooldown=1s",
        "password-reset.ip-max-requests=100000"})
class PasswordResetFlowIT {

    private static final Pattern LINK_TOKEN = Pattern.compile("http://portal\\.test/reset-password#token=(\\S+)");
    private static final String OLD = "Old-Pass-1";
    private static final String NEW = "New-Pass-2";
    private static final String INVALID_LINK = "Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn";
    private static final Timestamp LONG_AGO = Timestamp.valueOf("2020-01-01 00:00:00");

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
        insert("alice", "ACTIVE", true);
        insert("pending", "INACTIVE", false);
        insert("disabled", "INACTIVE", true);
    }

    private void insert(String username, String status, boolean verified) {
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, name, status, email, "
                + "email_verified) VALUES (NOW(6), ?, ?, ?, ?, ?, ?, ?)", LONG_AGO, username, encoder.encode(OLD),
                username, status, username + "@example.com", verified);
    }

    private ResultActions forgot(String email) throws Exception {
        return mvc.perform(post("/portal/forgot-password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\"}"));
    }

    private ResultActions reset(String token, String password) throws Exception {
        return mvc.perform(post("/portal/reset-password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + password + "\"}"));
    }

    private ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/portal/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    /** Waits for the async mail(s) and returns the reset tokens found in their links, oldest first. */
    private List<String> mailedTokens(int count) {
        ArgumentCaptor<MailMessage> captor = ArgumentCaptor.forClass(MailMessage.class);
        verify(mailSender, timeout(5000).times(count)).send(captor.capture());
        return captor.getAllValues().stream().map(m -> {
            Matcher matcher = LINK_TOKEN.matcher(m.text());
            assertThat(matcher.find()).as("link in mail text").isTrue();
            return matcher.group(1);
        }).toList();
    }

    private String requestAndReadToken(String username) throws Exception {
        int sentBefore = org.mockito.Mockito.mockingDetails(mailSender).getInvocations().size();
        forgot(username + "@example.com").andExpect(status().isAccepted());
        return mailedTokens(sentBefore + 1).get(sentBefore);
    }

    private int auditCount(String type) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM auth_audit_events WHERE event_type = ?", Integer.class, type);
    }

    @Test
    void resetChangesThePasswordAndTheLinkWorksOnlyOnce() throws Exception {
        String token = requestAndReadToken("alice");

        reset(token, NEW).andExpect(status().isNoContent());

        login("alice", NEW).andExpect(status().isOk());
        login("alice", OLD).andExpect(status().isUnauthorized());
        reset(token, "Third-Pass-3").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(INVALID_LINK));
        login("alice", NEW).andExpect(status().isOk());
    }

    @Test
    void whenTwoLinksWereRequestedTheNewerWorksAndTheOlderThenFails() throws Exception {
        forgot("alice@example.com").andExpect(status().isAccepted());
        Thread.sleep(1200); // the per-email cooldown (1 s in this test) must have passed
        forgot("alice@example.com").andExpect(status().isAccepted());
        List<String> tokens = mailedTokens(2);
        assertThat(tokens.get(0)).isNotEqualTo(tokens.get(1));

        reset(tokens.get(1), NEW).andExpect(status().isNoContent());
        reset(tokens.get(0), "Other-Pass-9").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(INVALID_LINK));
        login("alice", NEW).andExpect(status().isOk());
    }

    @Test
    void sessionsFromBeforeTheResetStopWorking() throws Exception {
        AuthFlow flow = AuthFlow.user(mvc);
        AuthFlow.Session before = flow.login("alice", OLD);
        flow.me(before.accessToken()).andExpect(status().isOk());

        reset(requestAndReadToken("alice"), NEW).andExpect(status().isNoContent());

        flow.me(before.accessToken()).andExpect(status().isUnauthorized());
        mvc.perform(post("/portal/refresh").header("X-Requested-With", "user-portal")
                        .cookie(new Cookie(flow.cookieName(), before.refreshToken())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anInactiveAccountWithAnUnverifiedEmailIsActivatedByTheReset() throws Exception {
        login("pending", OLD).andExpect(status().isForbidden());

        reset(requestAndReadToken("pending"), NEW).andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE username = 'pending'", String.class))
                .isEqualTo("ACTIVE");
        login("pending", NEW).andExpect(status().isOk());
    }

    @Test
    void anInactiveAccountWithAVerifiedEmailStaysInactive() throws Exception {
        reset(requestAndReadToken("disabled"), NEW).andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE username = 'disabled'", String.class))
                .isEqualTo("INACTIVE");
        login("disabled", NEW).andExpect(status().isForbidden());
    }

    @Test
    void resetWritesTheRowAndClearsLockoutKeysAndAudits() throws Exception {
        redis.opsForValue().set("user-login:fail:alice", "3");
        redis.opsForValue().set("user-login:lock:alice", "1");
        String oldHash = jdbc.queryForObject("SELECT password FROM users WHERE username = 'pending'", String.class);

        reset(requestAndReadToken("pending"), NEW).andExpect(status().isNoContent());
        reset(requestAndReadToken("alice"), NEW).andExpect(status().isNoContent());

        assertThat(redis.keys("user-login:*alice*")).isEmpty();
        var row = jdbc.queryForMap("SELECT password, email_verified, status, updated_at FROM users "
                + "WHERE username = 'pending'");
        assertThat((String) row.get("password")).isNotEqualTo(oldHash);
        assertThat(encoder.matches(NEW, (String) row.get("password"))).isTrue();
        assertThat(row.get("email_verified")).isEqualTo(true);
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(((java.time.LocalDateTime) row.get("updated_at")).isAfter(LONG_AGO.toLocalDateTime())).isTrue();
        assertThat(auditCount("PASSWORD_RESET_REQUESTED")).isEqualTo(2);
        assertThat(auditCount("PASSWORD_RESET")).isEqualTo(2);
    }

    @Test
    void unknownEmailGetsTheSameNeutralAnswerAndNoMail() throws Exception {
        String known = forgot("alice@example.com").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String unknown = forgot("nobody@example.com").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        assertThat(unknown).isEqualTo(known);
        mailedTokens(1);
        org.mockito.Mockito.verifyNoMoreInteractions(mailSender);
    }
}
