package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.usermanagement.audit.AuditEventType;
import com.example.usermanagement.audit.AuditService;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.LoginAttemptService;
import com.example.usermanagement.auth.PasswordFingerprint;
import com.example.usermanagement.auth.ServiceUnavailableException;
import com.example.usermanagement.auth.SessionRevocationService;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.config.AuthProperties;
import com.example.usermanagement.config.PasswordResetProperties;
import com.example.usermanagement.passwordreset.ForgotPasswordLimiter;
import com.example.usermanagement.passwordreset.InvalidResetTokenException;
import com.example.usermanagement.passwordreset.PasswordResetMailer;
import com.example.usermanagement.passwordreset.PasswordResetService;
import com.example.usermanagement.passwordreset.TooManyRequestsException;
import com.example.usermanagement.support.MutableClock;
import com.example.usermanagement.user.User;
import com.example.usermanagement.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.BeanUtils;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class PasswordResetServiceTest {

    private static final Instant START = Instant.parse("2026-12-07T08:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final ForgotPasswordLimiter limiter = mock(ForgotPasswordLimiter.class);
    private final PasswordResetMailer mailer = mock(PasswordResetMailer.class);
    private final SessionRevocationService revocations = mock(SessionRevocationService.class);
    private final LoginAttemptService attempts = mock(LoginAttemptService.class);
    private final AuditService audit = mock(AuditService.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private MutableClock clock;
    private TokenService tokens;
    private PasswordResetService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(START);
        tokens = new TokenService(
                new AuthProperties.Jwt("test-secret-that-is-definitely-longer-than-32-bytes", Duration.ofMinutes(15),
                        Duration.ofHours(24), Duration.ofSeconds(10)),
                new PasswordResetProperties(Duration.ofMinutes(15), Duration.ofSeconds(60), 10, Duration.ofHours(1)),
                clock);
        service = new PasswordResetService(users, limiter, tokens, mailer, revocations, attempts, audit, encoder,
                clock);
    }

    private User user(long id, String password) {
        User u = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(u, "id", id);
        ReflectionTestUtils.setField(u, "username", "alice");
        ReflectionTestUtils.setField(u, "email", " Alice@Example.com ");
        ReflectionTestUtils.setField(u, "password", password);
        return u;
    }

    private String tokenFor(User u) {
        return tokens.issueReset(u.getId(), PasswordFingerprint.of(u.getPassword())).value();
    }

    // ---- requestReset

    @Test
    void requestChecksIpFirstAndNormalizesEmail() {
        when(limiter.tryAcquireEmail("alice@example.com")).thenReturn(false);

        service.requestReset("  Alice@Example.COM ", "1.2.3.4");

        InOrder order = inOrder(limiter);
        order.verify(limiter).checkIp("1.2.3.4");
        order.verify(limiter).tryAcquireEmail("alice@example.com");
    }

    @Test
    void ipLimitPropagatesAndNothingElseHappens() {
        org.mockito.Mockito.doThrow(new TooManyRequestsException(Duration.ofSeconds(5))).when(limiter)
                .checkIp("1.2.3.4");

        assertThatThrownBy(() -> service.requestReset("a@b.c", "1.2.3.4")).isInstanceOf(TooManyRequestsException.class);

        verifyNoInteractions(users, mailer, audit);
    }

    @Test
    void coolingDownEmailDoesNoLookupAndSendsNothing() {
        when(limiter.tryAcquireEmail(anyString())).thenReturn(false);

        service.requestReset("a@b.c", "1.2.3.4");

        verifyNoInteractions(users, mailer);
    }

    @Test
    void unknownEmailSendsNothingAndAuditsWithoutAccount() {
        when(limiter.tryAcquireEmail("nobody@x.com")).thenReturn(true);
        when(users.findByNormalizedEmail("nobody@x.com")).thenReturn(Optional.empty());

        service.requestReset("nobody@x.com", "1.2.3.4");

        verifyNoInteractions(mailer);
        verify(audit).record(AccountRealm.USER, AuditEventType.PASSWORD_RESET_REQUESTED, null, null, null, "1.2.3.4");
    }

    @Test
    void ambiguousEmailIsTreatedAsNoAccount() {
        when(limiter.tryAcquireEmail("alice@example.com")).thenReturn(true);
        when(users.findByNormalizedEmail("alice@example.com"))
                .thenThrow(new IncorrectResultSizeDataAccessException(1, 2));

        assertThatCode(() -> service.requestReset("alice@example.com", "1.2.3.4")).doesNotThrowAnyException();

        verifyNoInteractions(mailer);
        verify(audit).record(AccountRealm.USER, AuditEventType.PASSWORD_RESET_REQUESTED, null, null, null, "1.2.3.4");
    }

    @Test
    void foundUserGetsMailWithTokenBoundToCurrentPassword() {
        User u = user(7L, "$2a$04$somehash");
        when(limiter.tryAcquireEmail("alice@example.com")).thenReturn(true);
        when(users.findByNormalizedEmail("alice@example.com")).thenReturn(Optional.of(u));

        service.requestReset("Alice@example.com", "1.2.3.4");

        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        verify(mailer).sendResetLink(eq(" Alice@Example.com "), token.capture());
        var claims = tokens.parseReset(token.getValue());
        assertThat(claims.accountId()).isEqualTo(7L);
        assertThat(claims.fingerprint()).isEqualTo(PasswordFingerprint.of("$2a$04$somehash"));
        verify(audit).record(AccountRealm.USER, AuditEventType.PASSWORD_RESET_REQUESTED, null, 7L, null, "1.2.3.4");
    }

    @Test
    void nullPasswordUserStillGetsMail() {
        User u = user(8L, null);
        when(limiter.tryAcquireEmail("alice@example.com")).thenReturn(true);
        when(users.findByNormalizedEmail("alice@example.com")).thenReturn(Optional.of(u));

        service.requestReset("alice@example.com", "1.2.3.4");

        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        verify(mailer).sendResetLink(anyString(), token.capture());
        assertThat(tokens.parseReset(token.getValue()).fingerprint()).isEqualTo(PasswordFingerprint.of(""));
    }

    @Test
    void rejectedMailTaskDoesNotFailTheRequest() {
        User u = user(7L, "$2a$04$h");
        when(limiter.tryAcquireEmail("alice@example.com")).thenReturn(true);
        when(users.findByNormalizedEmail("alice@example.com")).thenReturn(Optional.of(u));
        org.mockito.Mockito.doThrow(new TaskRejectedException("full")).when(mailer).sendResetLink(anyString(),
                anyString());

        assertThatCode(() -> service.requestReset("alice@example.com", "1.2.3.4")).doesNotThrowAnyException();

        verify(audit).record(AccountRealm.USER, AuditEventType.PASSWORD_RESET_REQUESTED, null, 7L, null, "1.2.3.4");
    }

    // ---- resetPassword

    @Test
    void resetSucceedsOnceAndRevokesSessionsAndClearsLockout() {
        User u = user(7L, encoder.encode("old-password"));
        when(users.findByIdForUpdate(7L)).thenReturn(Optional.of(u));
        String token = tokenFor(u);

        service.resetPassword(token, "new-password", "1.2.3.4");

        assertThat(encoder.matches("new-password", u.getPassword())).isTrue();
        assertThat(u.isEmailVerified()).isTrue();
        verify(users).saveAndFlush(u);
        verify(revocations).revokeAllSessions(AccountRealm.USER, 7L);
        verify(attempts).clear(AccountRealm.USER, "alice");
        verify(audit).record(AccountRealm.USER, AuditEventType.PASSWORD_RESET, "alice", 7L, null, "1.2.3.4");
        assertThat((LocalDateTime) ReflectionTestUtils.getField(u, "updatedAt")).isEqualTo(LocalDateTime.of(2026, 12, 7, 15, 0));
    }

    @Test
    void afterCommitTheCutoffIsWrittenAgainAtTheCommitInstant() {
        User u = user(7L, encoder.encode("old-password"));
        when(users.findByIdForUpdate(7L)).thenReturn(Optional.of(u));
        List<Instant> writes = new ArrayList<>();
        doAnswer(inv -> writes.add(clock.instant())).when(revocations).revokeAllSessions(AccountRealm.USER, 7L);

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.resetPassword(tokenFor(u), "new-password", "1.2.3.4");
            assertThat(writes).containsExactly(START);

            clock.advance(Duration.ofMillis(800)); // commit happens later than the in-transaction write
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(writes).containsExactly(START, START.plusMillis(800));
    }

    @Test
    void anAfterCommitCutoffFailureIsSwallowedBecauseTheResetIsAlreadyCommitted() {
        User u = user(7L, encoder.encode("old-password"));
        when(users.findByIdForUpdate(7L)).thenReturn(Optional.of(u));

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.resetPassword(tokenFor(u), "new-password", "1.2.3.4");
            doThrow(new ServiceUnavailableException()).when(revocations).revokeAllSessions(AccountRealm.USER, 7L);

            assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit)).doesNotThrowAnyException();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void anInTransactionCutoffFailurePropagatesSoTheResetRollsBack() {
        User u = user(7L, encoder.encode("old-password"));
        when(users.findByIdForUpdate(7L)).thenReturn(Optional.of(u));
        doThrow(new ServiceUnavailableException()).when(revocations).revokeAllSessions(AccountRealm.USER, 7L);

        assertThatThrownBy(() -> service.resetPassword(tokenFor(u), "new-password", "1.2.3.4"))
                .isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void secondUseOfSameTokenIsRejected() {
        User u = user(7L, encoder.encode("old-password"));
        when(users.findByIdForUpdate(7L)).thenReturn(Optional.of(u));
        String token = tokenFor(u);
        service.resetPassword(token, "new-password", "1.2.3.4");

        assertThatThrownBy(() -> service.resetPassword(token, "another-one", "1.2.3.4"))
                .isInstanceOf(InvalidResetTokenException.class);

        verify(audit).record(AccountRealm.USER, AuditEventType.PASSWORD_RESET_FAILED, null, 7L, null, "1.2.3.4");
    }

    @Test
    void resetWorksForNullPasswordUser() {
        User u = user(9L, null);
        when(users.findByIdForUpdate(9L)).thenReturn(Optional.of(u));

        service.resetPassword(tokenFor(u), "new-password", "1.2.3.4");

        assertThat(encoder.matches("new-password", u.getPassword())).isTrue();
    }

    @Test
    void badTokenIsRejectedAndAuditedWithoutAccount() {
        assertThatThrownBy(() -> service.resetPassword("garbage", "new-password", "1.2.3.4"))
                .isInstanceOf(InvalidResetTokenException.class);

        verify(audit).record(AccountRealm.USER, AuditEventType.PASSWORD_RESET_FAILED, null, null, null, "1.2.3.4");
        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(revocations, attempts);
    }

    @Test
    void unknownUserIsRejected() {
        String token = tokens.issueReset(99L, PasswordFingerprint.of("x")).value();
        when(users.findByIdForUpdate(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resetPassword(token, "new-password", "1.2.3.4"))
                .isInstanceOf(InvalidResetTokenException.class);

        verify(audit).record(AccountRealm.USER, AuditEventType.PASSWORD_RESET_FAILED, null, 99L, null, "1.2.3.4");
    }

    @Test
    void fingerprintMismatchIsRejected() {
        User u = user(7L, "$2a$04$current");
        when(users.findByIdForUpdate(7L)).thenReturn(Optional.of(u));
        String token = tokens.issueReset(7L, PasswordFingerprint.of("$2a$04$stale")).value();

        assertThatThrownBy(() -> service.resetPassword(token, "new-password", "1.2.3.4"))
                .isInstanceOf(InvalidResetTokenException.class);

        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(revocations, attempts);
    }
}
