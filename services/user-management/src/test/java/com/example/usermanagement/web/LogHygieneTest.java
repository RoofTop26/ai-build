package com.example.usermanagement.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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

/** T055: no System.out, and no passwords, hashes or tokens in the logs, even at DEBUG level. */
@ExtendWith(OutputCaptureExtension.class)
@WebMvcTest(controllers = AdminAuthController.class, properties = {
        "auth.jwt.secret=" + TestJwt.SECRET, "logging.level.root=DEBUG"})
@Import({WebTestConfig.class, AuthService.class, AdminAccountDirectory.class})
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
    AuditService audit;

    @MockitoBean
    LoginAttemptService attempts;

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

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
