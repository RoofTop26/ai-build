package com.example.usermanagement.admin;

import com.example.usermanagement.config.AuthProperties;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Dev profile only: creates the first admin from ADMIN_USERNAME / ADMIN_PASSWORD when the admins table is
 * empty. Never overwrites, never logs the password. Not registered in any other profile (production).
 */
@Component
@Profile("dev")
public class DevAdminBootstrap implements ApplicationRunner {

    static final int BCRYPT_MAX_BYTES = 72;
    private static final Logger log = LoggerFactory.getLogger(DevAdminBootstrap.class);

    private final AdminRepository admins;
    private final PasswordEncoder encoder;
    private final AuthProperties.Bootstrap bootstrap;

    public DevAdminBootstrap(AdminRepository admins, PasswordEncoder encoder, AuthProperties properties) {
        this.admins = admins;
        this.encoder = encoder;
        this.bootstrap = properties.bootstrap();
    }

    @Override
    public void run(ApplicationArguments args) {
        String username = bootstrap == null || bootstrap.username() == null ? "" : bootstrap.username().trim();
        String password = bootstrap == null ? null : bootstrap.password();

        if (admins.count() > 0) {
            log.info("Dev admin bootstrap skipped: admins table is not empty");
            return;
        }
        if (username.isEmpty()) {
            log.warn("Dev admin bootstrap skipped: ADMIN_USERNAME is not set");
            return;
        }
        if (password == null || password.isBlank()) {
            log.warn("Dev admin bootstrap skipped: ADMIN_PASSWORD is not set");
            return;
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            log.warn("Dev admin bootstrap skipped: ADMIN_PASSWORD is longer than {} bytes", BCRYPT_MAX_BYTES);
            return;
        }
        admins.save(new Admin(username, encoder.encode(password), true));
        log.info("Dev admin bootstrap created the first admin '{}'", username);
    }
}
