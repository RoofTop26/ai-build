package com.example.usermanagement.admin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Legacy {@code admins} row (data-model.md admins.*). Every row has role ADMIN.
 * Never serialize this entity to clients: it carries the password hash.
 */
@Entity
@Table(name = "admins")
public class Admin {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "username")
    private String username;

    /** BCrypt hash (legacy column name). */
    @Column(name = "password")
    private String password;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    protected Admin() {
    }

    public Admin(String username, String passwordHash, boolean active) {
        this.username = username;
        this.password = passwordHash;
        this.active = active;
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

    public boolean isActive() {
        return active;
    }

    @Override
    public String toString() {
        return "Admin[id=" + id + ", username=" + username + ", active=" + active + "]";
    }
}
