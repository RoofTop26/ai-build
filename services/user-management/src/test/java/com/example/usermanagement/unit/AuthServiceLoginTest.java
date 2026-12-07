package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.usermanagement.admin.Admin;
import com.example.usermanagement.admin.AdminRepository;
import com.example.usermanagement.audit.AuditEventType;
import com.example.usermanagement.audit.AuditService;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.InvalidCredentialsException;
import com.example.usermanagement.auth.LoginAttemptService;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.config.AuthProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** T023: AuthService.login. */
class AuthServiceLoginTest {

    private final AdminRepository repository = mock(AdminRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final LoginAttemptService attempts = mock(LoginAttemptService.class);
    private final PasswordEncoder encoder = spy(new BCryptPasswordEncoder(4));
    private final AuthProperties.Jwt jwt = new AuthProperties.Jwt("u".repeat(40), Duration.ofMinutes(15),
            Duration.ofHours(24), Duration.ofSeconds(10));
    private final TokenService tokens = new TokenService(jwt, Clock.systemUTC());
    private AuthService service;
    private Admin admin;

    @BeforeEach
    void setUp() {
        when(attempts.acquire(anyString())).thenReturn(Duration.ZERO);
        when(attempts.recordFailure(anyString())).thenReturn(Duration.ZERO);
        service = new AuthService(repository, encoder, tokens, audit, attempts,
                mock(SessionRevocationService.class), jwt, Clock.systemUTC());
        admin = new Admin("admin", encoder.encode("correct-pass"), true);
        ReflectionTestUtils.setField(admin, "id", 5L);
    }

    @Test
    void validCredentialsReturnSessionAndAuditSuccess() {
        when(repository.findByNormalizedUsername("admin")).thenReturn(Optional.of(admin));

        AuthService.LoginResult result = service.login("admin", "correct-pass", "10.0.0.1");

        assertThat(result.admin()).isSameAs(admin);
        assertThat(tokens.parseAccess(result.tokens().accessToken().value()).adminId()).isEqualTo(5L);
        verify(audit).record(eq(AuditEventType.LOGIN_SUCCESS), eq("admin"), eq(5L),
                eq(result.tokens().sessionId()), eq("10.0.0.1"));
    }

    @Test
    void usernameIsNormalizedBeforeLookup() {
        when(repository.findByNormalizedUsername("admin")).thenReturn(Optional.of(admin));

        service.login("  ADMIN ", "correct-pass", null);

        verify(repository).findByNormalizedUsername("admin");
    }

    @Test
    void wrongPasswordUnknownUserAndInactiveAccountFailIdentically() {
        Admin inactive = new Admin("old", encoder.encode("correct-pass"), false);
        when(repository.findByNormalizedUsername("admin")).thenReturn(Optional.of(admin));
        when(repository.findByNormalizedUsername("ghost")).thenReturn(Optional.empty());
        when(repository.findByNormalizedUsername("old")).thenReturn(Optional.of(inactive));

        var wrong = catchMessage(() -> service.login("admin", "bad-pass", null));
        var unknown = catchMessage(() -> service.login("ghost", "correct-pass", null));
        var disabled = catchMessage(() -> service.login("old", "correct-pass", null));

        assertThat(wrong).isEqualTo(unknown).isEqualTo(disabled)
                .isEqualTo("Tên đăng nhập hoặc mật khẩu không đúng");
        verify(audit).record(eq(AuditEventType.LOGIN_FAILURE), eq("ghost"), isNull(), isNull(), isNull());
    }

    @Test
    void unknownUserStillRunsABcryptCheck() {
        when(repository.findByNormalizedUsername("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login("ghost", "whatever", null))
                .isInstanceOf(InvalidCredentialsException.class);

        verify(encoder).matches(eq("whatever"), anyString());
    }

    @Test
    void adminWithNullPasswordCannotSignIn() {
        Admin broken = new Admin("nopass", null, true);
        when(repository.findByNormalizedUsername("nopass")).thenReturn(Optional.of(broken));

        assertThatThrownBy(() -> service.login("nopass", "x", null)).isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void passwordOver72BytesNeverReachesTheEncoder() {
        when(repository.findByNormalizedUsername("admin")).thenReturn(Optional.of(admin));
        String tooLong = "đ".repeat(40); // 80 bytes

        assertThatThrownBy(() -> service.login("admin", tooLong, null))
                .isInstanceOf(InvalidCredentialsException.class);

        verify(encoder, never()).matches(eq(tooLong), anyString());
    }

    private static String catchMessage(Runnable r) {
        try {
            r.run();
        } catch (InvalidCredentialsException e) {
            return e.getMessage();
        }
        throw new AssertionError("expected InvalidCredentialsException");
    }
}
