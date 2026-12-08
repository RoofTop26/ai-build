package com.example.usermanagement.auth;

/**
 * The two kinds of signed-in account (research U1–U5). Everything that differs between the admin portal and the
 * user portal lives here, so the auth services stay shared.
 */
public enum AccountRealm {

    ADMIN("ADMIN", "admin-login", "admin_refresh", "/admin", "admin-portal", false),
    USER("USER", "user-login", "user_refresh", "/portal", "user-portal", true);

    private final String role;
    private final String lockoutKeyPrefix;
    private final String refreshCookieName;
    private final String refreshCookiePath;
    private final String requestedWith;
    private final boolean revealInactive;

    AccountRealm(String role, String lockoutKeyPrefix, String refreshCookieName, String refreshCookiePath,
            String requestedWith, boolean revealInactive) {
        this.role = role;
        this.lockoutKeyPrefix = lockoutKeyPrefix;
        this.refreshCookieName = refreshCookieName;
        this.refreshCookiePath = refreshCookiePath;
        this.requestedWith = requestedWith;
        this.revealInactive = revealInactive;
    }

    /** JWT {@code role} claim and Spring Security role (without the {@code ROLE_} prefix). */
    public String role() {
        return role;
    }

    /** Redis key prefix of the failed-attempt counter and lock: {@code <prefix>:fail:<u>}, {@code <prefix>:lock:<u>}. */
    public String lockoutKeyPrefix() {
        return lockoutKeyPrefix;
    }

    public String refreshCookieName() {
        return refreshCookieName;
    }

    public String refreshCookiePath() {
        return refreshCookiePath;
    }

    /** Required {@code X-Requested-With} value on the refresh endpoint (CSRF guard, research R4/U5). */
    public String requestedWith() {
        return requestedWith;
    }

    /**
     * Whether an inactive account is told so after a correct password (research U3). Admins: no, the generic
     * credentials error is shown (001). Users: yes, as clarified on 2026-12-08.
     */
    public boolean revealInactive() {
        return revealInactive;
    }

    /** Realm for a JWT role claim. */
    public static AccountRealm fromRole(String role) {
        for (AccountRealm realm : values()) {
            if (realm.role.equals(role)) {
                return realm;
            }
        }
        throw new InvalidTokenException("unknown role");
    }
}
