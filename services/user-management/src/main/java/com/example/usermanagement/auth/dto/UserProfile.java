package com.example.usermanagement.auth.dto;

import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;

/** contracts/user-auth.openapi.yaml UserProfile. Never includes the password hash. */
public record UserProfile(long id, String username, String name, String role) {

    public static UserProfile of(AuthAccount account) {
        return new UserProfile(account.id(), account.username(), account.displayName(), AccountRealm.USER.role());
    }
}
