package com.example.usermanagement.auth;

/**
 * An account as the auth services see it, whatever table it comes from. {@code displayName} may be null.
 * Never serialize: it carries the password hash.
 */
public record AuthAccount(long id, String username, String displayName, String passwordHash, boolean active) {

    @Override
    public String toString() {
        return "AuthAccount[id=" + id + ", username=" + username + ", active=" + active + "]";
    }
}
