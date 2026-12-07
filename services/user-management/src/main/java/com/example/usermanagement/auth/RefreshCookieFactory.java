package com.example.usermanagement.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** Refresh token cookie: HttpOnly, Secure, SameSite=Strict, Path=/admin (research R4). */
@Component
public class RefreshCookieFactory {

    public static final String NAME = "admin_refresh";

    private final Clock clock;

    public RefreshCookieFactory(Clock clock) {
        this.clock = clock;
    }

    public ResponseCookie create(String token, Instant expiresAt) {
        Duration maxAge = Duration.between(clock.instant(), expiresAt);
        return base(token).maxAge(maxAge.isNegative() ? Duration.ZERO : maxAge).build();
    }

    public ResponseCookie clear() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private static ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value).httpOnly(true).secure(true).sameSite("Strict").path("/admin");
    }
}
