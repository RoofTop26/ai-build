package com.example.usermanagement.user;

import com.example.usermanagement.auth.AccountDirectory;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Portal users (legacy {@code users} table) for the auth services; active only when status is ACTIVE (research U3). */
@Component
public class UserAccountDirectory implements AccountDirectory {

    private final UserRepository users;

    public UserAccountDirectory(UserRepository users) {
        this.users = users;
    }

    @Override
    public AccountRealm realm() {
        return AccountRealm.USER;
    }

    @Override
    public Optional<AuthAccount> findByNormalizedUsername(String username) {
        return users.findByNormalizedUsername(username).map(UserAccountDirectory::toAccount);
    }

    @Override
    public Optional<AuthAccount> findById(long id) {
        return users.findById(id).map(UserAccountDirectory::toAccount);
    }

    static AuthAccount toAccount(User user) {
        return new AuthAccount(user.getId(), user.getUsername(), user.getName(), user.getPassword(), user.isActive());
    }
}
