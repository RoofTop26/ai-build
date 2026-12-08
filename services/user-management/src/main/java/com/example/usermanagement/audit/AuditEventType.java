package com.example.usermanagement.audit;

/** data-model.md auth_audit_events.event_type values. */
public enum AuditEventType {
    LOGIN_SUCCESS,
    LOGIN_FAILURE,
    /** Correct password, account not activated (002, research U3). */
    LOGIN_INACTIVE,
    LOCKED,
    REFRESH_FAILURE,
    REFRESH_REUSE,
    LOGOUT,
    PASSWORD_RESET_REQUESTED,
    PASSWORD_RESET,
    PASSWORD_RESET_FAILED
}
