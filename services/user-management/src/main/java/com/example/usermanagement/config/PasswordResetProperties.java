package com.example.usermanagement.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed {@code password-reset.*} settings (see application.yml). */
@ConfigurationProperties("password-reset")
public record PasswordResetProperties(Duration tokenTtl, Duration emailCooldown, int ipMaxRequests,
        Duration ipWindow) {
}
