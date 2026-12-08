package com.example.usermanagement.auth.dto;

import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;

/** contracts/admin-auth.openapi.yaml AdminProfile. Never includes the password hash. */
public record AdminProfile(long id, String username, String role) {

    public static AdminProfile of(AuthAccount account) {
        return new AdminProfile(account.id(), account.username(), AccountRealm.ADMIN.role());
    }
}
