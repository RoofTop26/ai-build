package com.example.usermanagement.auth.dto;

/** contracts/admin-auth.openapi.yaml AuthResponse. */
public record AuthResponse(String accessToken, long expiresIn, AdminProfile admin) {
}
