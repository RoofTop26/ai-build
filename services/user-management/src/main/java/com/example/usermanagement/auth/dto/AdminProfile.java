package com.example.usermanagement.auth.dto;

import com.example.usermanagement.admin.Admin;
import com.example.usermanagement.auth.TokenService;

/** contracts/admin-auth.openapi.yaml AdminProfile. Never includes the password hash. */
public record AdminProfile(long id, String username, String role) {

    public static AdminProfile of(Admin admin) {
        return new AdminProfile(admin.getId(), admin.getUsername(), TokenService.ROLE_ADMIN);
    }
}
