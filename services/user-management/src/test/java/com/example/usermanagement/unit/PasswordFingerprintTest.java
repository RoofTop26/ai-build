package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.usermanagement.auth.PasswordFingerprint;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class PasswordFingerprintTest {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @Test
    void isStableForTheSameHash() {
        String hash = encoder.encode("secret1");
        assertThat(PasswordFingerprint.of(hash)).isEqualTo(PasswordFingerprint.of(hash));
    }

    @Test
    void differsForTwoHashesOfTheSamePassword() {
        assertThat(PasswordFingerprint.of(encoder.encode("secret1")))
                .isNotEqualTo(PasswordFingerprint.of(encoder.encode("secret1")));
    }

    @Test
    void isTwentyTwoUrlSafeCharacters() {
        assertThat(PasswordFingerprint.of(encoder.encode("secret1"))).hasSize(22).matches("[A-Za-z0-9_-]{22}");
    }

    @Test
    void nullHashIsTheFingerprintOfTheEmptyString() {
        assertThat(PasswordFingerprint.of(null)).isEqualTo(PasswordFingerprint.of("")).hasSize(22);
    }
}
