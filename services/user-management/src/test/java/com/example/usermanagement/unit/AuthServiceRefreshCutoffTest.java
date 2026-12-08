package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.usermanagement.audit.AuditService;
import com.example.usermanagement.auth.AccountDirectory;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import com.example.usermanagement.auth.AuthService;
import com.example.usermanagement.auth.LoginAttemptService;
import com.example.usermanagement.auth.RefreshRejectedException;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.config.AuthProperties;
import com.example.usermanagement.config.PasswordResetProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Refresh is refused once an account-wide cut-off covers the refresh token (password reset). */
class AuthServiceRefreshCutoffTest {

    private final AuthProperties.Jwt jwt = new AuthProperties.Jwt("u".repeat(40), Duration.ofMinutes(15),
            Duration.ofHours(24), Duration.ofSeconds(10));
    private final TokenService tokens = new TokenService(jwt, new PasswordResetProperties(Duration.ofMinutes(15),
            Duration.ofSeconds(60), 10, Duration.ofHours(1)), Clock.systemUTC());
    private final SessionRevocationService revocations = mock(SessionRevocationService.class);
    private final AccountDirectory users = mock(AccountDirectory.class);
    private AuthService service;

    @BeforeEach
    void setUp() {
        when(users.realm()).thenReturn(AccountRealm.USER);
        when(users.findById(11L)).thenReturn(Optional.of(new AuthAccount(11L, "alice", "Alice", "$2a$10$x", true)));
        service = new AuthService(List.of(users), new BCryptPasswordEncoder(4), tokens, mock(AuditService.class),
                mock(LoginAttemptService.class), revocations, jwt, Clock.systemUTC());
    }

    @Test
    void refreshTokenIssuedBeforeTheCutoffIsRejectedAndTheSessionRevoked() {
        TokenService.TokenPair pair = tokens.issueForLogin(AccountRealm.USER, 11L);
        Instant iat = tokens.parseRefresh(pair.refreshToken().value()).issuedAt();
        when(revocations.isRevokedByCutoff(AccountRealm.USER, 11L, iat)).thenReturn(true);

        assertThatThrownBy(() -> service.refresh(AccountRealm.USER, pair.refreshToken().value(), null))
                .isInstanceOfSatisfying(RefreshRejectedException.class, e -> assertThat(e.clearCookie()).isTrue());

        verify(revocations).revokeSession(pair.sessionId());
        verify(revocations, never()).claimRotation(any(), any());
    }

    @Test
    void refreshTokenIssuedAfterTheCutoffRotates() {
        TokenService.TokenPair pair = tokens.issueForLogin(AccountRealm.USER, 11L);
        when(revocations.isRevokedByCutoff(any(), anyLong(), any())).thenReturn(false);
        when(revocations.claimRotation(any(), any())).thenReturn(Optional.empty());

        assertThat(service.refresh(AccountRealm.USER, pair.refreshToken().value(), null).tokens()).isNotNull();
    }
}
