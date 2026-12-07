package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.usermanagement.auth.InvalidTokenException;
import com.example.usermanagement.auth.TokenService;
import com.example.usermanagement.auth.TokenService.AccessClaims;
import com.example.usermanagement.auth.TokenService.RefreshClaims;
import com.example.usermanagement.auth.TokenService.TokenPair;
import com.example.usermanagement.config.AuthProperties;
import com.example.usermanagement.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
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
        tokens = new TokenService(jwt(SECRET), clock);
    }

    private static AuthProperties.Jwt jwt(String secret) {
        return new AuthProperties.Jwt(secret, Duration.ofMinutes(15), Duration.ofHours(24), Duration.ofSeconds(10));
    }

    @Test
    void issuesAccessAndRefreshTokensForANewSession() {
        TokenPair pair = tokens.issueForLogin(42L);

        AccessClaims access = tokens.parseAccess(pair.accessToken().value());
        assertThat(access.adminId()).isEqualTo(42L);
        assertThat(access.role()).isEqualTo("ADMIN");
        assertThat(access.sessionId()).isEqualTo(pair.sessionId());
        assertThat(access.expiresAt()).isEqualTo(START.plus(Duration.ofMinutes(15)));

        RefreshClaims refresh = tokens.parseRefresh(pair.refreshToken().value());
        assertThat(refresh.adminId()).isEqualTo(42L);
        assertThat(refresh.sessionId()).isEqualTo(pair.sessionId());
        assertThat(refresh.expiresAt()).isEqualTo(START.plus(Duration.ofHours(24)));
        assertThat(refresh.tokenId()).isNotEqualTo(access.tokenId());
    }

    @Test
    void eachLoginStartsADistinctSession() {
        assertThat(tokens.issueForLogin(1L).sessionId()).isNotEqualTo(tokens.issueForLogin(1L).sessionId());
    }

    @Test
    void refreshTokenIsRejectedAsAccessToken() {
        TokenPair pair = tokens.issueForLogin(1L);
        assertThatThrownBy(() -> tokens.parseAccess(pair.refreshToken().value()))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void accessTokenIsRejectedAsRefreshToken() {
        TokenPair pair = tokens.issueForLogin(1L);
        assertThatThrownBy(() -> tokens.parseRefresh(pair.accessToken().value()))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void expiredAccessTokenIsRejected() {
        TokenPair pair = tokens.issueForLogin(1L);
        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        assertThatThrownBy(() -> tokens.parseAccess(pair.accessToken().value()))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void expiredRefreshTokenIsRejected() {
        TokenPair pair = tokens.issueForLogin(1L);
        clock.advance(Duration.ofHours(24).plusSeconds(1));
        assertThatThrownBy(() -> tokens.parseRefresh(pair.refreshToken().value()))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void tamperedTokenIsRejected() {
        String token = tokens.issueForLogin(1L).accessToken().value();
        String[] parts = token.split("\\.");
        String tampered = parts[0] + "." + parts[1] + "." + new StringBuilder(parts[2]).reverse();
        assertThatThrownBy(() -> tokens.parseAccess(tampered)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        TokenService other = new TokenService(jwt("another-secret-that-is-also-longer-than-32-bytes"), clock);
        String foreign = other.issueForLogin(1L).accessToken().value();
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
        TokenPair first = tokens.issueForLogin(7L);
        clock.advance(Duration.ofHours(3));

        TokenPair second = tokens.rotate(tokens.parseRefresh(first.refreshToken().value()));

        RefreshClaims refreshed = tokens.parseRefresh(second.refreshToken().value());
        assertThat(second.sessionId()).isEqualTo(first.sessionId());
        assertThat(refreshed.adminId()).isEqualTo(7L);
        assertThat(refreshed.expiresAt()).isEqualTo(START.plus(Duration.ofHours(24)));
        assertThat(refreshed.tokenId()).isNotEqualTo(tokens.parseRefresh(first.refreshToken().value()).tokenId());
        assertThat(tokens.parseAccess(second.accessToken().value()).expiresAt())
                .isEqualTo(START.plus(Duration.ofHours(3)).plus(Duration.ofMinutes(15)));
    }

    @Test
    void accessTokenNeverOutlivesTheSession() {
        TokenPair first = tokens.issueForLogin(7L);
        clock.advance(Duration.ofHours(23).plusMinutes(55));

        TokenPair late = tokens.rotate(tokens.parseRefresh(first.refreshToken().value()));

        assertThat(tokens.parseAccess(late.accessToken().value()).expiresAt())
                .isEqualTo(START.plus(Duration.ofHours(24)));
    }

    @Test
    void shortSecretIsRefusedAtStartup() {
        assertThatThrownBy(() -> new TokenService(jwt("too-short"), clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32");
    }

    @Test
    void blankSecretIsRefusedAtStartup() {
        assertThatThrownBy(() -> new TokenService(jwt(""), clock)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TokenService(jwt(null), clock)).isInstanceOf(IllegalStateException.class);
    }
}
