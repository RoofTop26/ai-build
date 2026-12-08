package com.example.usermanagement.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;

/**
 * Short digest of a password hash, embedded in reset tokens so a token stops working once the password changes.
 * First 16 bytes of SHA-256 over the UTF-8 hash, base64url without padding (22 characters).
 */
public final class PasswordFingerprint {

    private static final int BYTES = 16;

    private PasswordFingerprint() {
    }

    public static String of(String passwordHash) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((passwordHash == null ? "" : passwordHash).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(digest, BYTES));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
