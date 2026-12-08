package com.example.usermanagement.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Refresh token cookie per realm: HttpOnly, Secure, SameSite=Strict; {@code admin_refresh} on Path=/admin,
 * {@code user_refresh} on Path=/portal (research R4, 002 U5).
 */
@Component
public class RefreshCookieFactory {

    private final Clock clock;

    public RefreshCookieFactory(Clock clock) {
        this.clock = clock;
    }

    public ResponseCookie create(AccountRealm realm, String token, Instant expiresAt) {
        Duration maxAge = Duration.between(clock.instant(), expiresAt);
        return base(realm, token).maxAge(maxAge.isNegative() ? Duration.ZERO : maxAge).build();
    }

    public ResponseCookie clear(AccountRealm realm) {
        return base(realm, "").maxAge(Duration.ZERO).build();
    }

    private static ResponseCookie.ResponseCookieBuilder base(AccountRealm realm, String value) {
        return ResponseCookie.from(realm.refreshCookieName(), value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path(realm.refreshCookiePath());
    }
}
