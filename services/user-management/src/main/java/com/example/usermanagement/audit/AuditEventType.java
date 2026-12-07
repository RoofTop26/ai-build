package com.example.usermanagement.audit;

/** data-model.md auth_audit_events.event_type values. */
public enum AuditEventType {
    LOGIN_SUCCESS,
    LOGIN_FAILURE,
    LOCKED,
    REFRESH_FAILURE,
    REFRESH_REUSE,
    LOGOUT
}
