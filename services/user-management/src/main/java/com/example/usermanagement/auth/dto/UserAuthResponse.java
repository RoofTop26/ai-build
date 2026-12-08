package com.example.usermanagement.auth.dto;

/** contracts/user-auth.openapi.yaml AuthResponse. */
public record UserAuthResponse(String accessToken, long expiresIn, UserProfile user) {
}
