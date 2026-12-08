package com.example.usermanagement.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.usermanagement.config.AuthProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(OutputCaptureExtension.class)
class DevAdminBootstrapTest {

    private static final String PASSWORD = "S3cret-Dev-Pass!";

    private final AdminRepository repository = mock(AdminRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder();

    private static AuthProperties props(String username, String password) {
        return new AuthProperties(
                new AuthProperties.Jwt("x".repeat(40), Duration.ofMinutes(15), Duration.ofHours(24), Duration.ofSeconds(10)),
                new AuthProperties.Lockout(5, Duration.ofMinutes(15)),
                new AuthProperties.Cors(java.util.List.of("http://localhost:5173")),
                new AuthProperties.Bootstrap(username, password));
    }

    private void run(String username, String password) throws Exception {
        new DevAdminBootstrap(repository, encoder, props(username, password)).run(new DefaultApplicationArguments());
    }

    @Test
    void createsFirstAdminWhenTableIsEmpty(CapturedOutput output) throws Exception {
        when(repository.count()).thenReturn(0L);

        run("  rootadmin ", PASSWORD);

        ArgumentCaptor<Admin> saved = ArgumentCaptor.forClass(Admin.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getUsername()).isEqualTo("rootadmin");
        assertThat(saved.getValue().isActive()).isTrue();
        assertThat(saved.getValue().getPassword()).startsWith("$2").isNotEqualTo(PASSWORD);
        assertThat(encoder.matches(PASSWORD, saved.getValue().getPassword())).isTrue();
        assertThat(output).doesNotContain(PASSWORD);
    }

    @Test
    void doesNothingWhenAnAdminAlreadyExists(CapturedOutput output) throws Exception {
        when(repository.count()).thenReturn(1L);

        run("rootadmin", PASSWORD);

        verify(repository, never()).save(any());
        assertThat(output).doesNotContain(PASSWORD);
    }

    @Test
    void warnsAndSkipsWhenUsernameMissing(CapturedOutput output) throws Exception {
        when(repository.count()).thenReturn(0L);

        run("  ", PASSWORD);

        verify(repository, never()).save(any());
        assertThat(output).contains("WARN").contains("ADMIN_USERNAME").doesNotContain(PASSWORD);
    }

    @Test
    void warnsAndSkipsWhenPasswordMissing(CapturedOutput output) throws Exception {
        when(repository.count()).thenReturn(0L);

        run("rootadmin", null);

        verify(repository, never()).save(any());
        assertThat(output).contains("WARN").contains("ADMIN_PASSWORD");
    }

    @Test
    void warnsAndSkipsWhenPasswordExceedsBcryptLimit(CapturedOutput output) throws Exception {
        when(repository.count()).thenReturn(0L);
        String tooLong = "mật-khẩu-".repeat(10); // > 72 bytes in UTF-8

        run("rootadmin", tooLong);

        verify(repository, never()).save(any());
        assertThat(output).contains("WARN").doesNotContain(tooLong);
    }

    private ApplicationContextRunner contextRunner() {
        return new ApplicationContextRunner()
                .withBean(AdminRepository.class, () -> repository)
                .withBean(PasswordEncoder.class, () -> encoder)
                .withBean(AuthProperties.class, () -> props("rootadmin", PASSWORD))
                .withUserConfiguration(DevAdminBootstrap.class);
    }

    @Test
    void registeredOnlyUnderDevProfile() {
        contextRunner().withPropertyValues("spring.profiles.active=dev")
                .run(ctx -> assertThat(ctx).hasSingleBean(DevAdminBootstrap.class));
        contextRunner().withPropertyValues("spring.profiles.active=prod")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(DevAdminBootstrap.class));
        contextRunner()
                .run(ctx -> assertThat(ctx).doesNotHaveBean(DevAdminBootstrap.class));
    }
}
