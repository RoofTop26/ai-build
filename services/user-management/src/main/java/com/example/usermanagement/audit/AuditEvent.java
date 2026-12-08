package com.example.usermanagement.audit;

import com.example.usermanagement.auth.AccountRealm;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Security audit record (data-model.md auth_audit_events.id, .event_type, .username, .account_id, .account_type,
 * .session_id, .ip, .created_at). Never holds passwords or tokens.
 */
@Entity
@Table(name = "auth_audit_events")
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "event_type", nullable = false, length = 30)
    private AuditEventType eventType;

    @Column(name = "username")
    private String username;

    /** Id within the realm given by {@link #accountType}. */
    @Column(name = "account_id")
    private Long accountId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "account_type", nullable = false, length = 10)
    private AccountRealm accountType;

    @Column(name = "session_id", length = 36)
    private String sessionId;

    @Column(name = "ip", length = 45)
    private String ip;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AuditEvent() {
    }

    public AuditEvent(AccountRealm accountType, AuditEventType eventType, String username, Long accountId,
            String sessionId, String ip, Instant createdAt) {
        this.accountType = accountType;
        this.eventType = eventType;
        this.username = username;
        this.accountId = accountId;
        this.sessionId = sessionId;
        this.ip = ip;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public AuditEventType getEventType() {
        return eventType;
    }

    public String getUsername() {
        return username;
    }

    public Long getAccountId() {
        return accountId;
    }

    public AccountRealm getAccountType() {
        return accountType;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getIp() {
        return ip;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
