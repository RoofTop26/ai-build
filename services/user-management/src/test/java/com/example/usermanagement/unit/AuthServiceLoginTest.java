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
import com.example.usermanagement.auth.AccountInactiveException;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.InvalidCredentialsException;
import com.example.usermanagement.auth.LoginAttemptService;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.config.AuthProperties;
import com.example.usermanagement.config.PasswordResetProperties;
import com.example.usermanagement.support.MutableClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** T023 (001) / T010, T022 (002): AuthService.login for realms ADMIN and USER, behind the AccountDirectory port. */
class AuthServiceLoginTest {

    private final AuditService audit = mock(AuditService.class);
    private final LoginAttemptService attempts = mock(LoginAttemptService.class);
    private final PasswordEncoder encoder = spy(new BCryptPasswordEncoder(4));
    private final AuthProperties.Jwt jwt = new AuthProperties.Jwt("u".repeat(40), Duration.ofMinutes(15),
            Duration.ofHours(24), Duration.ofSeconds(10));
    private final TokenService tokens = new TokenService(jwt, new PasswordResetProperties(Duration.ofMinutes(15),
            Duration.ofSeconds(60), 10, Duration.ofHours(1)), Clock.systemUTC());
    private final SessionRevocationService revocations = mock(SessionRevocationService.class);
    private final MutableClock clock = new MutableClock(Instant.now());
    private final FakeDirectory admins = new FakeDirectory(AccountRealm.ADMIN);
    private final FakeDirectory users = new FakeDirectory(AccountRealm.USER);
    private AuthService service;
    private AuthAccount admin;

    @BeforeEach
    void setUp() {
        when(attempts.acquire(any(), anyString())).thenReturn(Duration.ZERO);
        when(attempts.recordFailure(any(), anyString())).thenReturn(Duration.ZERO);
        service = new AuthService(List.of(admins, users), encoder, tokens, audit, attempts, revocations, jwt,
                clock);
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

    // ---- 002 T022: realm USER (research U3) ----

    private AuthAccount user(long id, String username, String password, boolean active) {
        return users.add(new AuthAccount(id, username, "Name " + id, password == null ? null : encoder.encode(password),
                active));
    }

    @Test
    void activeUserGetsAUserSession() {
        user(11L, "alice", "user-pass", true);

        AuthService.LoginResult result = service.login(AccountRealm.USER, " Alice ", "user-pass", "10.0.0.2");

        assertThat(result.account().id()).isEqualTo(11L);
        assertThat(tokens.parseAccess(result.tokens().accessToken().value()).role()).isEqualTo("USER");
        assertThat(tokens.parseRefresh(result.tokens().refreshToken().value()).realm()).isEqualTo(AccountRealm.USER);
        verify(attempts).recordSuccess(AccountRealm.USER, "alice");
        verify(audit).record(eq(AccountRealm.USER), eq(AuditEventType.LOGIN_SUCCESS), eq("alice"), eq(11L),
                eq(result.tokens().sessionId()), eq("10.0.0.2"));
    }

    @Test
    void userRealmLooksUpUsersOnly() {
        assertThatThrownBy(() -> service.login(AccountRealm.USER, "admin", "correct-pass", null))
                .isInstanceOf(InvalidCredentialsException.class);
        assertThat(admins.lookups).isEmpty();
    }

    @Test
    void unknownUserWrongPasswordAndNullPasswordGetTheGenericErrorWithOneBcryptCheckEach() {
        user(12L, "bob", "user-pass", true);
        user(13L, "nopass", null, true);

        var unknown = catchMessage(() -> service.login(AccountRealm.USER, "ghost", "user-pass", null));
        var wrong = catchMessage(() -> service.login(AccountRealm.USER, "bob", "bad-pass", null));
        var noPassword = catchMessage(() -> service.login(AccountRealm.USER, "nopass", "user-pass", null));

        assertThat(unknown).isEqualTo(wrong).isEqualTo(noPassword).isEqualTo(InvalidCredentialsException.MESSAGE);
        verify(encoder).matches(eq("bad-pass"), anyString());
        verify(encoder, org.mockito.Mockito.times(2)).matches(eq("user-pass"), anyString());
        verify(attempts, org.mockito.Mockito.times(3)).recordFailure(eq(AccountRealm.USER), anyString());
    }

    @Test
    void inactiveUserWithWrongPasswordGetsTheGenericErrorAndTheFailureCounts() {
        user(14L, "pending", "user-pass", false);

        assertThat(catchMessage(() -> service.login(AccountRealm.USER, "pending", "bad-pass", null)))
                .isEqualTo(InvalidCredentialsException.MESSAGE);

        verify(attempts).recordFailure(AccountRealm.USER, "pending");
        verify(attempts, never()).recordSuccess(any(), anyString());
    }

    @Test
    void inactiveUserWithCorrectPasswordIsToldTheAccountIsNotActivated() {
        user(15L, "pending", "user-pass", false);

        assertThatThrownBy(() -> service.login(AccountRealm.USER, "pending", "user-pass", "10.0.0.3"))
                .isInstanceOf(AccountInactiveException.class)
                .hasMessage("Tài khoản chưa được kích hoạt");

        // The password was right, so the failure counter is cleared; no session is started.
        verify(attempts).recordSuccess(AccountRealm.USER, "pending");
        verify(attempts, never()).recordFailure(any(), anyString());
        verify(audit).record(eq(AccountRealm.USER), eq(AuditEventType.LOGIN_INACTIVE), eq("pending"), eq(15L),
                isNull(), eq("10.0.0.3"));
        verify(audit, never()).record(any(), eq(AuditEventType.LOGIN_SUCCESS), any(), any(), any(), any());
    }

    @Test
    void inactiveCheckRunsExactlyOneBcryptComparison() {
        user(16L, "pending", "user-pass", false);

        assertThatThrownBy(() -> service.login(AccountRealm.USER, "pending", "user-pass", null))
                .isInstanceOf(AccountInactiveException.class);

        verify(encoder, org.mockito.Mockito.times(1)).matches(eq("user-pass"), anyString());
    }

    @Test
    void lockIsCheckedBeforeTheInactiveCheck() {
        user(17L, "pending", "user-pass", false);
        when(attempts.acquire(AccountRealm.USER, "pending")).thenReturn(Duration.ofMinutes(10));

        assertThatThrownBy(() -> service.login(AccountRealm.USER, "pending", "user-pass", null))
                .isInstanceOf(com.example.usermanagement.auth.AccountLockedException.class);
        verify(encoder, never()).matches(eq("user-pass"), anyString());
    }

    @Test
    void userPasswordOver72BytesFailsGenerically() {
        user(18L, "carol", "user-pass", true);

        assertThat(catchMessage(() -> service.login(AccountRealm.USER, "carol", "đ".repeat(40), null)))
                .isEqualTo(InvalidCredentialsException.MESSAGE);
    }

    @Test
    void adminRealmNeverRevealsInactiveStatus() {
        admins.add(new AuthAccount(8L, "retired", null, encoder.encode("correct-pass"), false));

        assertThat(catchMessage(() -> service.login(AccountRealm.ADMIN, "retired", "correct-pass", null)))
                .isEqualTo(InvalidCredentialsException.MESSAGE);
    }

    // ---- 003 R11 #2: a sign-in that raced a password reset

    @Test
    void loginThatStartedAtOrBeforeTheResetCutoffIsRefusedWithoutCountingAFailure() {
        user(19L, "dave", "user-pass", true);
        Instant authStart = clock.instant();
        // The account row is read after the start instant was taken; the reset commits during the BCrypt check.
        users.onLookup = () -> clock.advance(Duration.ofMillis(120));
        when(revocations.startedAtOrBeforeCutoff(AccountRealm.USER, 19L, authStart)).thenReturn(true);

        assertThat(catchMessage(() -> service.login(AccountRealm.USER, "dave", "user-pass", "10.0.0.4")))
                .isEqualTo(InvalidCredentialsException.MESSAGE);

        verify(revocations).startedAtOrBeforeCutoff(AccountRealm.USER, 19L, authStart);
        verify(attempts, never()).recordFailure(any(), anyString());
        verify(attempts, never()).recordSuccess(any(), anyString());
        verify(audit).record(eq(AccountRealm.USER), eq(AuditEventType.LOGIN_FAILURE), eq("dave"), eq(19L), isNull(),
                eq("10.0.0.4"));
        verify(audit, never()).record(any(), eq(AuditEventType.LOGIN_SUCCESS), any(), any(), any(), any());
    }

    @Test
    void loginThatStartedAfterTheResetCutoffSucceeds() {
        user(20L, "erin", "user-pass", true);
        Instant authStart = clock.instant();
        when(revocations.startedAtOrBeforeCutoff(AccountRealm.USER, 20L, authStart)).thenReturn(false);

        AuthService.LoginResult result = service.login(AccountRealm.USER, "erin", "user-pass", null);

        assertThat(result.account().id()).isEqualTo(20L);
        verify(revocations).startedAtOrBeforeCutoff(AccountRealm.USER, 20L, authStart);
        verify(attempts).recordSuccess(AccountRealm.USER, "erin");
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
        Runnable onLookup = () -> { };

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
            onLookup.run();
            return Optional.ofNullable(byUsername.get(username));
        }

        @Override
        public Optional<AuthAccount> findById(long id) {
            return byUsername.values().stream().filter(a -> a.id() == id).findFirst();
        }
    }
}
