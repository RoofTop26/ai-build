package com.example.usermanagement.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Legacy {@code users} row (data-model.md users.id, users.username, users.password, users.name, users.status,
 * users.email) plus {@code email_verified} (V5). Only the password reset writes it. Other legacy columns are not
 * mapped and never written.
 * Never serialize this entity to clients: it carries the password hash.
 */
@Entity
@Table(name = "users")
public class User {

    @Id
    private Long id;

    @Column(name = "username")
    private String username;

    /** BCrypt hash (legacy column name). */
    @Column(name = "password")
    private String password;

    @Column(name = "name")
    private String name;

    /** Legacy MySQL ENUM('ACTIVE','INACTIVE'), nullable; NULL counts as not activated. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private UserStatus status;

    @Column(name = "email")
    private String email;

    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected User() {
    }

    public Long getId() {
        return id;
    }

    public String getUsername() {
        return username;
    }

    public String getPassword() {
        return password;
    }

    public String getName() {
        return name;
    }

    public UserStatus getStatus() {
        return status;
    }

    public String getEmail() {
        return email;
    }

    public boolean isEmailVerified() {
        return emailVerified;
    }

    /**
     * Stores the new hash. An account whose email was never verified is activated (the reset link proves mailbox
     * ownership) and marked verified; a verified account keeps its status (an admin may have deactivated it).
     */
    public void applyPasswordReset(String newHash, LocalDateTime now) {
        this.password = newHash;
        if (!emailVerified) {
            this.status = UserStatus.ACTIVE;
        }
        this.emailVerified = true;
        this.updatedAt = now;
    }

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    @Override
    public String toString() {
        return "User[id=" + id + ", username=" + username + ", status=" + status + "]";
    }
}
