package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.usermanagement.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** 003: email lookup on the writable users mapping, Testcontainers only. */
@Testcontainers
@SpringBootTest(properties = "auth.jwt.secret=integration-test-secret-longer-than-32-bytes")
class UserRepositoryIT {

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository users;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, email, status) "
                + "VALUES (NOW(6), NOW(6), 'alice', '$2a$10$hash', 'alice@example.com', 'ACTIVE')");
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password) "
                + "VALUES (NOW(6), NOW(6), 'noemail', '$2a$10$hash')");
    }

    @Test
    void findsUserByTrimmedCaseInsensitiveEmail() {
        var found = users.findByNormalizedEmail("  Alice@Example.COM ").orElseThrow();
        assertThat(found.getUsername()).isEqualTo("alice");
        assertThat(found.getEmail()).isEqualTo("alice@example.com");
        assertThat(found.isEmailVerified()).isFalse();
    }

    @Test
    void unknownEmailIsEmpty() {
        assertThat(users.findByNormalizedEmail("nobody@example.com")).isEmpty();
    }

    @Test
    void nullEmailRowsNeverMatch() {
        assertThat(users.findByNormalizedEmail("")).isEmpty();
        assertThat(users.findByNormalizedEmail("   ")).isEmpty();
    }
}
