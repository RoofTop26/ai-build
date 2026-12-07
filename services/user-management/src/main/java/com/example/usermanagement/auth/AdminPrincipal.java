package com.example.usermanagement.auth;

/** Authenticated admin taken from a valid access token. */
public record AdminPrincipal(long adminId, String sessionId) {
}
