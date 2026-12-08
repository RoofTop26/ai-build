package com.example.usermanagement.auth;

import com.example.usermanagement.auth.AuthService.LoginResult;
import com.example.usermanagement.auth.TokenService.IssuedToken;
import com.example.usermanagement.error.ErrorResponse;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** Shared HTTP shape of a session for both portals: access token in the body, refresh token in the realm's cookie. */
@Component
public class SessionResponses {

    /** Builds the realm-specific response body (e.g. AuthResponse with an AdminProfile). */
    @FunctionalInterface
    public interface BodyFactory<T> {
        T create(String accessToken, long expiresInSeconds, AuthAccount account);
    }

    private final RefreshCookieFactory cookies;
    private final Clock clock;

    public SessionResponses(RefreshCookieFactory cookies, Clock clock) {
        this.cookies = cookies;
        this.clock = clock;
    }

    /** 200 with the body and a fresh refresh cookie. */
    public <T> ResponseEntity<T> session(AccountRealm realm, LoginResult result, BodyFactory<T> body) {
        IssuedToken access = result.tokens().accessToken();
        IssuedToken refresh = result.tokens().refreshToken();
        long millis = Duration.between(clock.instant(), access.expiresAt()).toMillis();
        long expiresIn = Math.max(0, (millis + 999) / 1000);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookies.create(realm, refresh.value(), refresh.expiresAt()).toString())
                .body(body.create(access.value(), expiresIn, result.account()));
    }

    /** 204 that clears the realm's refresh cookie (sign-out). */
    public ResponseEntity<Void> signedOut(AccountRealm realm) {
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear(realm).toString()).build();
    }

    /** 401 for a refused renewal; the cookie is cleared when the session is over. */
    public ResponseEntity<ErrorResponse> refreshRejected(AccountRealm realm, RefreshRejectedException e) {
        var response = ResponseEntity.status(HttpStatus.UNAUTHORIZED);
        if (e.clearCookie()) {
            response.header(HttpHeaders.SET_COOKIE, cookies.clear(realm).toString());
        }
        return response.body(new ErrorResponse(RefreshRejectedException.MESSAGE));
    }
}
