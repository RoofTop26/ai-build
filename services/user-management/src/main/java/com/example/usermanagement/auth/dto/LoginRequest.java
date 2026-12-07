package com.example.usermanagement.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** contracts/admin-auth.openapi.yaml LoginRequest. */
public record LoginRequest(
        @NotBlank @Size(max = 255) String username,
        @NotBlank @MaxUtf8Bytes(72) String password) {

    @Override
    public String toString() {
        return "LoginRequest[username=" + username + "]";
    }
}
