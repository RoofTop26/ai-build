package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.InvalidTokenException;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.auth.TokenService.AccessClaims;
import com.example.usermanagement.auth.TokenService.RefreshClaims;
import com.example.usermanagement.auth.TokenService.TokenPair;
import com.example.usermanagement.auth.TokenService.IssuedToken;
import com.example.usermanagement.auth.TokenService.ResetClaims;
import com.example.usermanagement.config.AuthProperties;
import com.example.usermanagement.config.PasswordResetProperties;
import com.example.usermanagement.support.MutableClock;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TokenServiceTest {

    private static final String SECRET = "test-secret-that-is-definitely-longer-than-32-bytes";
    private static final Instant START = Instant.parse("2026-12-07T08:00:00Z");

    private MutableClock clock;
    private TokenService tokens;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(START);
        tokens = new TokenService(jwt(SECRET), reset(), clock);
    }

    private static AuthProperties.Jwt jwt(String secret) {
        return new AuthProperties.Jwt(secret, Duration.ofMinutes(15), Duration.ofHours(24), Duration.ofSeconds(10));
    }

    private static PasswordResetProperties reset() {
        return new PasswordResetProperties(Duration.ofMinutes(15), Duration.ofSeconds(60), 10, Duration.ofHours(1));
    }

    private static String forged(String typ, String purpose) {
        var b = Jwts.builder()
                .subject("9")
                .id(UUID.randomUUID().toString())
                .claim("typ", typ)
                .claim("pwf", "fp")
                .issuedAt(Date.from(START))
                .expiration(Date.from(START.plus(Duration.ofMinutes(15))));
        if (purpose != null) {
            b.claim("purpose", purpose);
        }
        return b.signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256).compact();
    }

    @Test
    void resetTokenRoundTripsAccountAndFingerprint() {
        IssuedToken issued = tokens.issueReset(42L, "fp-abc");

        ResetClaims claims = tokens.parseReset(issued.value());

        assertThat(claims.accountId()).isEqualTo(42L);
        assertThat(claims.fingerprint()).isEqualTo("fp-abc");
        assertThat(claims.tokenId()).isEqualTo(issued.tokenId());
        assertThat(claims.expiresAt()).isEqualTo(START.plus(Duration.ofMinutes(15)));
        assertThat(issued.expiresAt()).isEqualTo(START.plus(Duration.ofMinutes(15)));
    }

    @Test
    void expiredResetTokenIsRejected() {
        String token = tokens.issueReset(42L, "fp").value();
        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        assertThatThrownBy(() -> tokens.parseReset(token)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void tamperedResetTokenIsRejected() {
        String[] parts = tokens.issueReset(42L, "fp").value().split("\\.");
        String tampered = parts[0] + "." + parts[1] + "." + new StringBuilder(parts[2]).reverse();
        assertThatThrownBy(() -> tokens.parseReset(tampered)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void accessAndRefreshTokensAreNotResetTokens() {
        TokenPair pair = tokens.issueForLogin(AccountRealm.USER, 1L);
        assertThatThrownBy(() -> tokens.parseReset(pair.accessToken().value()))
                .isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> tokens.parseReset(pair.refreshToken().value()))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void resetTokenWithoutPurposeOrWithAnotherPurposeIsRejected() {
        assertThatThrownBy(() -> tokens.parseReset(forged("reset", null))).isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> tokens.parseReset(forged("reset", "other"))).isInstanceOf(InvalidTokenException.class);
        assertThat(tokens.parseReset(forged("reset", "reset")).accountId()).isEqualTo(9L);
    }

    @Test
    void resetTokenIsNotAnAccessOrRefreshToken() {
        String token = tokens.issueReset(42L, "fp").value();
        assertThatThrownBy(() -> tokens.parseAccess(token)).isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> tokens.parseRefresh(token)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void accessAndRefreshClaimsExposeIssuedAt() {
        clock.advance(Duration.ofMillis(1500));
        TokenPair pair = tokens.issueForLogin(AccountRealm.USER, 1L);
        assertThat(tokens.parseAccess(pair.accessToken().value()).issuedAt()).isEqualTo(START.plusSeconds(1));
        assertThat(tokens.parseRefresh(pair.refreshToken().value()).issuedAt()).isEqualTo(START.plusSeconds(1));
    }

    @Test
    void issuesAccessAndRefreshTokensForANewSession() {
        TokenPair pair = tokens.issueForLogin(AccountRealm.ADMIN, 42L);

        AccessClaims access = tokens.parseAccess(pair.accessToken().value());
        assertThat(access.accountId()).isEqualTo(42L);
        assertThat(access.role()).isEqualTo("ADMIN");
        assertThat(access.sessionId()).isEqualTo(pair.sessionId());
        assertThat(access.expiresAt()).isEqualTo(START.plus(Duration.ofMinutes(15)));

        RefreshClaims refresh = tokens.parseRefresh(pair.refreshToken().value());
        assertThat(refresh.accountId()).isEqualTo(42L);
        assertThat(refresh.sessionId()).isEqualTo(pair.sessionId());
        assertThat(refresh.expiresAt()).isEqualTo(START.plus(Duration.ofHours(24)));
        assertThat(refresh.tokenId()).isNotEqualTo(access.tokenId());
    }

    @Test
    void eachLoginStartsADistinctSession() {
        assertThat(tokens.issueForLogin(AccountRealm.ADMIN, 1L).sessionId()).isNotEqualTo(tokens.issueForLogin(AccountRealm.ADMIN, 1L).sessionId());
    }

    @Test
    void refreshTokenIsRejectedAsAccessToken() {
        TokenPair pair = tokens.issueForLogin(AccountRealm.ADMIN, 1L);
        assertThatThrownBy(() -> tokens.parseAccess(pair.refreshToken().value()))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void accessTokenIsRejectedAsRefreshToken() {
        TokenPair pair = tokens.issueForLogin(AccountRealm.ADMIN, 1L);
        assertThatThrownBy(() -> tokens.parseRefresh(pair.accessToken().value()))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void expiredAccessTokenIsRejected() {
        TokenPair pair = tokens.issueForLogin(AccountRealm.ADMIN, 1L);
        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        assertThatThrownBy(() -> tokens.parseAccess(pair.accessToken().value()))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void expiredRefreshTokenIsRejected() {
        TokenPair pair = tokens.issueForLogin(AccountRealm.ADMIN, 1L);
        clock.advance(Duration.ofHours(24).plusSeconds(1));
        assertThatThrownBy(() -> tokens.parseRefresh(pair.refreshToken().value()))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void tamperedTokenIsRejected() {
        String token = tokens.issueForLogin(AccountRealm.ADMIN, 1L).accessToken().value();
        String[] parts = token.split("\\.");
        String tampered = parts[0] + "." + parts[1] + "." + new StringBuilder(parts[2]).reverse();
        assertThatThrownBy(() -> tokens.parseAccess(tampered)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        TokenService other = new TokenService(jwt("another-secret-that-is-also-longer-than-32-bytes"), reset(), clock);
        String foreign = other.issueForLogin(AccountRealm.ADMIN, 1L).accessToken().value();
        assertThatThrownBy(() -> tokens.parseAccess(foreign)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void unsignedTokenIsRejected() {
        String unsigned = "eyJhbGciOiJub25lIn0.eyJzdWIiOiIxIiwicm9sZSI6IkFETUlOIiwidHlwIjoiYWNjZXNzIn0.";
        assertThatThrownBy(() -> tokens.parseAccess(unsigned)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void garbageIsRejected() {
        assertThatThrownBy(() -> tokens.parseAccess("not-a-jwt")).isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> tokens.parseRefresh(null)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void rotationKeepsSessionAndAbsoluteRefreshExpiry() {
        TokenPair first = tokens.issueForLogin(AccountRealm.ADMIN, 7L);
        clock.advance(Duration.ofHours(3));

        TokenPair second = tokens.rotate(tokens.parseRefresh(first.refreshToken().value()));

        RefreshClaims refreshed = tokens.parseRefresh(second.refreshToken().value());
        assertThat(second.sessionId()).isEqualTo(first.sessionId());
        assertThat(refreshed.accountId()).isEqualTo(7L);
        assertThat(refreshed.expiresAt()).isEqualTo(START.plus(Duration.ofHours(24)));
        assertThat(refreshed.tokenId()).isNotEqualTo(tokens.parseRefresh(first.refreshToken().value()).tokenId());
        assertThat(tokens.parseAccess(second.accessToken().value()).expiresAt())
                .isEqualTo(START.plus(Duration.ofHours(3)).plus(Duration.ofMinutes(15)));
    }

    @Test
    void accessTokenNeverOutlivesTheSession() {
        TokenPair first = tokens.issueForLogin(AccountRealm.ADMIN, 7L);
        clock.advance(Duration.ofHours(23).plusMinutes(55));

        TokenPair late = tokens.rotate(tokens.parseRefresh(first.refreshToken().value()));

        assertThat(tokens.parseAccess(late.accessToken().value()).expiresAt())
                .isEqualTo(START.plus(Duration.ofHours(24)));
    }

    @Test
    void shortSecretIsRefusedAtStartup() {
        assertThatThrownBy(() -> new TokenService(jwt("too-short"), reset(), clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32");
    }

    @Test
    void blankSecretIsRefusedAtStartup() {
        assertThatThrownBy(() -> new TokenService(jwt(""), reset(), clock)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TokenService(jwt(null), reset(), clock)).isInstanceOf(IllegalStateException.class);
    }

    // 002 (research U2): the realm travels in both tokens so sessions never cross portals.

    @Test
    void userSessionCarriesRoleUserInBothTokens() {
        TokenPair pair = tokens.issueForLogin(AccountRealm.USER, 9L);

        AccessClaims access = tokens.parseAccess(pair.accessToken().value());
        assertThat(access.accountId()).isEqualTo(9L);
        assertThat(access.role()).isEqualTo("USER");

        RefreshClaims refresh = tokens.parseRefresh(pair.refreshToken().value());
        assertThat(refresh.accountId()).isEqualTo(9L);
        assertThat(refresh.realm()).isEqualTo(AccountRealm.USER);
    }

    @Test
    void adminRefreshTokenCarriesRealmAdmin() {
        TokenPair pair = tokens.issueForLogin(AccountRealm.ADMIN, 1L);

        assertThat(tokens.parseRefresh(pair.refreshToken().value()).realm()).isEqualTo(AccountRealm.ADMIN);
    }

    @Test
    void rotationKeepsTheRealm() {
        TokenPair first = tokens.issueForLogin(AccountRealm.USER, 9L);

        TokenPair second = tokens.rotate(tokens.parseRefresh(first.refreshToken().value()));

        assertThat(tokens.parseRefresh(second.refreshToken().value()).realm()).isEqualTo(AccountRealm.USER);
        assertThat(tokens.parseAccess(second.accessToken().value()).role()).isEqualTo("USER");
    }

    @Test
    void refreshTokenWithoutRoleIsRejected() {
        // Shape of a 001 refresh token, issued before the role claim existed.
        String legacy = signedRefresh(null);

        assertThatThrownBy(() -> tokens.parseRefresh(legacy)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void refreshTokenWithUnknownRoleIsRejected() {
        assertThatThrownBy(() -> tokens.parseRefresh(signedRefresh("ROOT"))).isInstanceOf(InvalidTokenException.class);
    }

    private static String signedRefresh(String role) {
        var b = Jwts.builder()
                .subject("1")
                .id(UUID.randomUUID().toString())
                .claim("sid", UUID.randomUUID().toString())
                .claim("typ", "refresh")
                .issuedAt(Date.from(START))
                .expiration(Date.from(START.plus(Duration.ofHours(24))));
        if (role != null) {
            b.claim("role", role);
        }
        return b.signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256).compact();
    }
}
