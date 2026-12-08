package com.example.usermanagement.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * Legacy {@code users} row, read-only for sign-in (data-model.md users.id, users.username, users.password,
 * users.name, users.status). Other legacy columns are not mapped and never written.
 * Never serialize this entity to clients: it carries the password hash.
 */
@Entity
@Immutable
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

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    @Override
    public String toString() {
        return "User[id=" + id + ", username=" + username + ", status=" + status + "]";
    }
}
