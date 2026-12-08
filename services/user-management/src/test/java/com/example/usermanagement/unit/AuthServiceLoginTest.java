package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.usermanagement.audit.AuditEventType;
import com.example.usermanagement.audit.AuditService;
import com.example.usermanagement.auth.AccountDirectory;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.InvalidCredentialsException;
import com.example.usermanagement.auth.LoginAttemptService;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.config.AuthProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** T023 (001) / T010 (002): AuthService.login for realm ADMIN, behind the AccountDirectory port. */
class AuthServiceLoginTest {

    private final AuditService audit = mock(AuditService.class);
    private final LoginAttemptService attempts = mock(LoginAttemptService.class);
    private final PasswordEncoder encoder = spy(new BCryptPasswordEncoder(4));
    private final AuthProperties.Jwt jwt = new AuthProperties.Jwt("u".repeat(40), Duration.ofMinutes(15),
            Duration.ofHours(24), Duration.ofSeconds(10));
    private final TokenService tokens = new TokenService(jwt, Clock.systemUTC());
    private final FakeDirectory admins = new FakeDirectory(AccountRealm.ADMIN);
    private AuthService service;
    private AuthAccount admin;

    @BeforeEach
    void setUp() {
        when(attempts.acquire(any(), anyString())).thenReturn(Duration.ZERO);
        when(attempts.recordFailure(any(), anyString())).thenReturn(Duration.ZERO);
        service = new AuthService(List.of(admins), encoder, tokens, audit, attempts,
                mock(SessionRevocationService.class), jwt, Clock.systemUTC());
        admin = admins.add(new AuthAccount(5L, "admin", null, encoder.encode("correct-pass"), true));
    }

    @Test
    void validCredentialsReturnSessionAndAuditSuccess() {
        AuthService.LoginResult result = service.login(AccountRealm.ADMIN, "admin", "correct-pass", "10.0.0.1");

        assertThat(result.account()).isEqualTo(admin);
        assertThat(tokens.parseAccess(result.tokens().accessToken().value()).accountId()).isEqualTo(5L);
        assertThat(tokens.parseAccess(result.tokens().accessToken().value()).role()).isEqualTo("ADMIN");
        verify(audit).record(eq(AccountRealm.ADMIN), eq(AuditEventType.LOGIN_SUCCESS), eq("admin"), eq(5L),
                eq(result.tokens().sessionId()), eq("10.0.0.1"));
    }

    @Test
    void usernameIsNormalizedBeforeLookup() {
        service.login(AccountRealm.ADMIN, "  ADMIN ", "correct-pass", null);

        assertThat(admins.lookups).containsExactly("admin");
    }

    @Test
    void wrongPasswordUnknownUserAndInactiveAccountFailIdentically() {
        admins.add(new AuthAccount(6L, "old", null, encoder.encode("correct-pass"), false));

        var wrong = catchMessage(() -> service.login(AccountRealm.ADMIN, "admin", "bad-pass", null));
        var unknown = catchMessage(() -> service.login(AccountRealm.ADMIN, "ghost", "correct-pass", null));
        var disabled = catchMessage(() -> service.login(AccountRealm.ADMIN, "old", "correct-pass", null));

        assertThat(wrong).isEqualTo(unknown).isEqualTo(disabled)
                .isEqualTo("Tên đăng nhập hoặc mật khẩu không đúng");
        verify(audit).record(eq(AccountRealm.ADMIN), eq(AuditEventType.LOGIN_FAILURE), eq("ghost"), isNull(),
                isNull(), isNull());
    }

    @Test
    void unknownUserStillRunsABcryptCheck() {
        assertThatThrownBy(() -> service.login(AccountRealm.ADMIN, "ghost", "whatever", null))
                .isInstanceOf(InvalidCredentialsException.class);

        verify(encoder).matches(eq("whatever"), anyString());
    }

    @Test
    void adminWithNullPasswordCannotSignIn() {
        admins.add(new AuthAccount(7L, "nopass", null, null, true));

        assertThatThrownBy(() -> service.login(AccountRealm.ADMIN, "nopass", "x", null))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void passwordOver72BytesNeverReachesTheEncoder() {
        String tooLong = "đ".repeat(40); // 80 bytes

        assertThatThrownBy(() -> service.login(AccountRealm.ADMIN, "admin", tooLong, null))
                .isInstanceOf(InvalidCredentialsException.class);

        verify(encoder, never()).matches(eq(tooLong), anyString());
    }

    @Test
    void attemptsAreCountedInTheAdminRealm() {
        catchMessage(() -> service.login(AccountRealm.ADMIN, "admin", "bad-pass", null));

        verify(attempts).acquire(AccountRealm.ADMIN, "admin");
        verify(attempts).recordFailure(AccountRealm.ADMIN, "admin");
    }

    private static String catchMessage(Runnable r) {
        try {
            r.run();
        } catch (InvalidCredentialsException e) {
            return e.getMessage();
        }
        throw new AssertionError("expected InvalidCredentialsException");
    }

    /** In-memory AccountDirectory; usernames are stored already normalized. */
    static final class FakeDirectory implements AccountDirectory {

        private final AccountRealm realm;
        private final Map<String, AuthAccount> byUsername = new HashMap<>();
        final List<String> lookups = new java.util.ArrayList<>();

        FakeDirectory(AccountRealm realm) {
            this.realm = realm;
        }

        AuthAccount add(AuthAccount account) {
            byUsername.put(account.username().toLowerCase(), account);
            return account;
        }

        @Override
        public AccountRealm realm() {
            return realm;
        }

        @Override
        public Optional<AuthAccount> findByNormalizedUsername(String username) {
            lookups.add(username);
            return Optional.ofNullable(byUsername.get(username));
        }

        @Override
        public Optional<AuthAccount> findById(long id) {
            return byUsername.values().stream().filter(a -> a.id() == id).findFirst();
        }
    }
}
