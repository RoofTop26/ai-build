package com.example.usermanagement.auth;

/** Authenticated account taken from a valid access token: id within the realm named by {@code role}. */
public record AccountPrincipal(long accountId, String role, String sessionId) {

    public AccountRealm realm() {
        return AccountRealm.fromRole(role);
    }
}
