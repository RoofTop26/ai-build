package com.example.usermanagement.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import com.example.usermanagement.user.User;
import com.example.usermanagement.user.UserAccountDirectory;
import com.example.usermanagement.user.UserRepository;
import com.example.usermanagement.user.UserStatus;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

/** T022 (002): only data-model.md users.status = ACTIVE counts as active; NULL and INACTIVE do not. */
class UserAccountDirectoryTest {

    private final UserRepository repository = mock(UserRepository.class);
    private final UserAccountDirectory directory = new UserAccountDirectory(repository);

    private static User user(long id, UserStatus status) {
        User u = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(u, "id", id);
        ReflectionTestUtils.setField(u, "username", "u" + id);
        ReflectionTestUtils.setField(u, "password", "$2a$10$hash");
        ReflectionTestUtils.setField(u, "name", "User " + id);
        ReflectionTestUtils.setField(u, "status", status);
        return u;
    }

    @Test
    void mapsUsersToUserRealmAccounts() {
        when(repository.findById(1L)).thenReturn(Optional.of(user(1L, UserStatus.ACTIVE)));

        AuthAccount account = directory.findById(1L).orElseThrow();

        assertThat(directory.realm()).isEqualTo(AccountRealm.USER);
        assertThat(account).isEqualTo(new AuthAccount(1L, "u1", "User 1", "$2a$10$hash", true));
    }

    @Test
    void onlyActiveStatusIsActive() {
        when(repository.findByNormalizedUsername("u2")).thenReturn(Optional.of(user(2L, UserStatus.INACTIVE)));
        when(repository.findByNormalizedUsername("u3")).thenReturn(Optional.of(user(3L, null)));

        assertThat(directory.findByNormalizedUsername("u2").orElseThrow().active()).isFalse();
        assertThat(directory.findByNormalizedUsername("u3").orElseThrow().active()).isFalse();
    }
}
