package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.usermanagement.user.User;
import com.example.usermanagement.user.UserStatus;
import java.time.LocalDateTime;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

class UserPasswordResetTest {

    static Stream<Arguments> cases() {
        return Stream.of(
                Arguments.of(UserStatus.INACTIVE, false, UserStatus.ACTIVE, true),
                Arguments.of(null, false, UserStatus.ACTIVE, true),
                Arguments.of(UserStatus.INACTIVE, true, UserStatus.INACTIVE, true),
                Arguments.of(UserStatus.ACTIVE, false, UserStatus.ACTIVE, true));
    }

    @ParameterizedTest
    @MethodSource("cases")
    void applyPasswordResetSetsHashActivatesUnverifiedAndVerifies(UserStatus beforeStatus, boolean beforeVerified,
            UserStatus afterStatus, boolean afterVerified) {
        User user = newUser();
        ReflectionTestUtils.setField(user, "status", beforeStatus);
        ReflectionTestUtils.setField(user, "emailVerified", beforeVerified);
        ReflectionTestUtils.setField(user, "password", "old");
        LocalDateTime now = LocalDateTime.of(2026, 12, 8, 10, 0);

        user.applyPasswordReset("h", now);

        assertThat(user.getPassword()).isEqualTo("h");
        assertThat(user.getStatus()).isEqualTo(afterStatus);
        assertThat(user.isEmailVerified()).isEqualTo(afterVerified);
        assertThat(ReflectionTestUtils.getField(user, "updatedAt")).isEqualTo(now);
    }

    private static User newUser() {
        return BeanUtils.instantiateClass(User.class);
    }
}
