package com.example.usermanagement.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.usermanagement.admin.Admin;
import com.example.usermanagement.admin.AdminAccountDirectory;
import com.example.usermanagement.admin.AdminRepository;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.audit.AuditService;
import com.example.usermanagement.auth.AdminAuthController;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.LoginAttemptService;
import com.example.usermanagement.auth.UserAuthController;
import com.example.usermanagement.config.AsyncConfig;
import com.example.usermanagement.mail.MailMessage;
import com.example.usermanagement.mail.MailSender;
import com.example.usermanagement.mail.MailgunProperties;
import com.example.usermanagement.passwordreset.ForgotPasswordLimiter;
import com.example.usermanagement.passwordreset.PasswordResetController;
import com.example.usermanagement.passwordreset.PasswordResetMailer;
import com.example.usermanagement.passwordreset.PasswordResetService;
import com.example.usermanagement.user.User;
import com.example.usermanagement.user.UserAccountDirectory;
import com.example.usermanagement.user.UserRepository;
import com.example.usermanagement.user.UserStatus;
import org.springframework.beans.BeanUtils;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import com.example.usermanagement.support.AuthFlow;
import com.example.usermanagement.support.TestJwt;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

/**
 * T055 (001) and T049 (002): no System.out, and no passwords, hashes or tokens in the logs, even at DEBUG level, for
 * both portals.
 */
@ExtendWith(OutputCaptureExtension.class)
@WebMvcTest(controllers = {AdminAuthController.class, UserAuthController.class, PasswordResetController.class},
        properties = {
        "auth.jwt.secret=" + TestJwt.SECRET, "logging.level.root=DEBUG", "mailgun.portal-url=http://portal.test"})
@Import({WebTestConfig.class, AuthService.class, AdminAccountDirectory.class, UserAccountDirectory.class,
        PasswordResetService.class, PasswordResetMailer.class, AsyncConfig.class})
@EnableConfigurationProperties(MailgunProperties.class)
class LogHygieneTest {

    private static final String PASSWORD = "Sup3r-Secret-Pa55";
    private static final Pattern FORBIDDEN_CALLS = Pattern.compile("System\\.(out|err)|printStackTrace\\(");

    @Autowired
    MockMvc mvc;

    @Autowired
    PasswordEncoder encoder;

    @MockitoBean
    AdminRepository admins;

    @MockitoBean
    UserRepository users;

    @MockitoBean
    AuditService audit;

    @MockitoBean
    LoginAttemptService attempts;

    @MockitoBean
    ForgotPasswordLimiter limiter;

    /** Only the provider call is faked: the real mailer builds the link, so the log check below can fail. */
    @MockitoBean
    MailSender mailSender;

    @Test
    void mainSourcesUseSlf4jOnly() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            List<Path> offenders = files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> FORBIDDEN_CALLS.matcher(read(p)).find())
                    .toList();
            assertThat(offenders).isEmpty();
        }
    }

    @Test
    void authFlowsLogNoSecrets(CapturedOutput output) throws Exception {
        String hash = encoder.encode(PASSWORD);
        Admin admin = new Admin("admin", hash, true);
        ReflectionTestUtils.setField(admin, "id", 1L);
        when(admins.findByNormalizedUsername("admin")).thenReturn(Optional.of(admin));
        when(admins.findById(1L)).thenReturn(Optional.of(admin));
        when(attempts.acquire(eq(AccountRealm.ADMIN), anyString())).thenReturn(Duration.ZERO);
        when(attempts.recordFailure(eq(AccountRealm.ADMIN), anyString())).thenReturn(Duration.ZERO);
        AuthFlow flow = new AuthFlow(mvc);

        AuthFlow.Session session = flow.login("admin", PASSWORD);
        mvc.perform(post("/admin/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong-" + PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized());
        AuthFlow.Session renewed = AuthFlow.session(flow.refresh(session.refreshToken())
                .andExpect(status().isOk()).andReturn().getResponse());
        flow.me(renewed.accessToken()).andExpect(status().isOk());
        flow.logout(renewed.accessToken(), renewed.refreshToken()).andExpect(status().isNoContent());
        flow.refresh("not-a-token-" + session.refreshToken()).andExpect(status().isUnauthorized());

        assertThat(output.getAll())
                .doesNotContain(PASSWORD)
                .doesNotContain(hash)
                .doesNotContain(session.accessToken())
                .doesNotContain(session.refreshToken())
                .doesNotContain(renewed.accessToken())
                .doesNotContain(renewed.refreshToken());
    }

    @Test
    void userPortalFlowsLogNoSecrets(CapturedOutput output) throws Exception {
        String hash = encoder.encode(PASSWORD);
        User alice = user(7L, "alice", hash, UserStatus.ACTIVE);
        when(users.findByNormalizedUsername("alice")).thenReturn(Optional.of(alice));
        when(users.findById(7L)).thenReturn(Optional.of(alice));
        when(users.findByNormalizedUsername("pending"))
                .thenReturn(Optional.of(user(8L, "pending", hash, UserStatus.INACTIVE)));
        when(attempts.acquire(eq(AccountRealm.USER), anyString())).thenReturn(Duration.ZERO);
        when(attempts.recordFailure(eq(AccountRealm.USER), anyString())).thenReturn(Duration.ZERO);
        AuthFlow flow = AuthFlow.user(mvc);

        AuthFlow.Session session = flow.login("alice", PASSWORD);
        mvc.perform(post("/portal/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice\",\"password\":\"wrong-" + PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/portal/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"pending\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden());
        AuthFlow.Session renewed = flow.sessionOf(flow.refresh(session.refreshToken())
                .andExpect(status().isOk()).andReturn().getResponse());
        flow.me(renewed.accessToken()).andExpect(status().isOk());
        flow.logout(renewed.accessToken(), renewed.refreshToken()).andExpect(status().isNoContent());
        flow.refresh("not-a-token-" + session.refreshToken()).andExpect(status().isUnauthorized());

        assertThat(output.getAll())
                .doesNotContain(PASSWORD)
                .doesNotContain(hash)
                .doesNotContain(session.accessToken())
                .doesNotContain(session.refreshToken())
                .doesNotContain(renewed.accessToken())
                .doesNotContain(renewed.refreshToken());
    }

    /** Request + reset: neither the token, the link fragment nor the passwords reach the log. */
    @Test
    void passwordResetFlowLogsNoSecrets(CapturedOutput output) throws Exception {
        String oldHash = encoder.encode(PASSWORD);
        User alice = user(7L, "alice", oldHash, UserStatus.ACTIVE);
        set(alice, "email", "alice@example.com");
        when(users.findByNormalizedEmail("alice@example.com")).thenReturn(Optional.of(alice));
        when(users.findByIdForUpdate(7L)).thenReturn(Optional.of(alice));
        when(limiter.tryAcquireEmail("alice@example.com")).thenReturn(true);

        mvc.perform(post("/portal/forgot-password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\"}"))
                .andExpect(status().isAccepted());
        ArgumentCaptor<MailMessage> mail = ArgumentCaptor.forClass(MailMessage.class);
        verify(mailSender, timeout(5000)).send(mail.capture());
        java.util.regex.Matcher link = java.util.regex.Pattern
                .compile("http://portal\\.test/reset-password#token=(\\S+)").matcher(mail.getValue().text());
        assertThat(link.find()).as("link in mail text").isTrue();
        String tokenValue = link.group(1);

        String newPassword = "Brand-New-Pa55";
        mvc.perform(post("/portal/reset-password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + tokenValue + "\",\"newPassword\":\""
                                + newPassword + "\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/portal/reset-password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + tokenValue + "\",\"newPassword\":\""
                                + newPassword + "\"}"))
                .andExpect(status().isBadRequest());

        assertThat(output.getAll())
                .doesNotContain(tokenValue)
                .doesNotContain("reset-password#")
                .doesNotContain(PASSWORD)
                .doesNotContain(newPassword)
                .doesNotContain(oldHash)
                .doesNotContain(alice.getPassword());
    }

    /** Plain reflection: ReflectionTestUtils logs the values it sets at DEBUG, which would put the hash in the log. */
    private static User user(long id, String username, String hash, UserStatus status) {
        User u = BeanUtils.instantiateClass(User.class);
        set(u, "id", id);
        set(u, "username", username);
        set(u, "password", hash);
        set(u, "status", status);
        return u;
    }

    private static void set(Object target, String name, Object value) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
