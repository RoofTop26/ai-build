package com.example.usermanagement.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed {@code auth.*} settings (see application.yml). */
@ConfigurationProperties("auth")
public record AuthProperties(Jwt jwt, Lockout lockout, Cors cors, Bootstrap bootstrap) {

    /** Signing secret and token lifetimes. */
    public record Jwt(String secret, Duration accessTokenTtl, Duration refreshTokenTtl, Duration refreshReuseGrace) {
    }

    /** Failed sign-in limit and lock period. */
    public record Lockout(int maxAttempts, Duration lockDuration) {
    }

    /** Single origin allowed to call the API with credentials. */
    public record Cors(String allowedOrigin) {
    }

    /** Dev-only first admin credentials ({@code ADMIN_USERNAME} / {@code ADMIN_PASSWORD}). */
    public record Bootstrap(String username, String password) {
    }
}
