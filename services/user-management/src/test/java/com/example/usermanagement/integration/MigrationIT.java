package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.usermanagement.admin.Admin;
import com.example.usermanagement.admin.AdminRepository;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * T008: Flyway V1 (legacy baseline) + V2 against Testcontainers MySQL only.
 * The real database is never touched.
 */
@Testcontainers
@SpringBootTest(properties = "auth.jwt.secret=integration-test-secret-longer-than-32-bytes")
class MigrationIT {

    /** The legacy admins table exactly as found by T007 on the real database. */
    static final String LEGACY_ADMINS_DDL = """
            CREATE TABLE admins (
              id bigint NOT NULL AUTO_INCREMENT,
              password varchar(255) DEFAULT NULL,
              username varchar(255) DEFAULT NULL,
              PRIMARY KEY (id)
            )""";

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
            .withUsername("root")
            .withPassword("test")
            // Same SQL mode quirk as the real server: double quotes are identifiers.
            .withCommand("--sql-mode=ANSI_QUOTES,ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,"
                    + "NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AdminRepository admins;

    // (a) fresh database: V1 + V2 run, Hibernate validate passed (context started)
    @Test
    void freshDatabaseGetsV1AndV2AndPassesHibernateValidation() {
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank", String.class);
        assertThat(versions).containsExactly("1", "2");
        assertThat(columns(jdbc, "admins")).containsExactly("id", "password", "username", "active");
        assertThat(columns(jdbc, "auth_audit_events"))
                .containsExactly("id", "event_type", "username", "admin_id", "session_id", "ip", "created_at");
    }

    @Test
    void repositoryFindsAdminByTrimmedCaseInsensitiveUsername() {
        Admin saved = admins.save(new Admin("MixedCase", "$2a$10$hash", true));

        assertThat(admins.findByNormalizedUsername("  mixedcase ")).get()
                .extracting(Admin::getId).isEqualTo(saved.getId());
        assertThat(admins.findByNormalizedUsername("other")).isEmpty();
    }

    // (b) legacy database: baseline-on-migrate skips V1, V2 adds active + unique username
    @Test
    void legacyDatabaseIsBaselinedAndUpgradedWithoutTouchingExistingColumns() throws Exception {
        String db = createDatabase("legacy_case");
        try (Connection c = connect(db); Statement s = c.createStatement()) {
            s.execute(LEGACY_ADMINS_DDL);
            s.execute("CREATE TABLE users (id bigint NOT NULL AUTO_INCREMENT, username varchar(255), PRIMARY KEY (id))");
            s.execute("INSERT INTO admins (username, password) VALUES ('admin', '$2a$10$legacyhash')");
        }

        flyway(db).migrate();

        try (Connection c = connect(db); Statement s = c.createStatement()) {
            List<String> history = strings(s, "SELECT CONCAT(version, ':', type) FROM flyway_schema_history ORDER BY installed_rank");
            assertThat(history).containsExactly("1:BASELINE", "2:SQL");
            assertThat(strings(s, "SELECT CONCAT(username, '|', password, '|', active) FROM admins"))
                    .containsExactly("admin|$2a$10$legacyhash|1");
            assertThat(strings(s, "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() "
                    + "AND TABLE_NAME = 'admins' AND COLUMN_NAME = 'username' AND NON_UNIQUE = 0"))
                    .containsExactly("1");
            assertThat(strings(s, "SELECT COUNT(*) FROM users")).containsExactly("0");
            assertThatThrownBy(() -> s.execute("INSERT INTO admins (username, password) VALUES ('ADMIN', 'x')"))
                    .isInstanceOf(SQLException.class);
        }
    }

    // (c) duplicate usernames make V2 fail
    @Test
    void duplicateUsernamesMakeV2Fail() throws Exception {
        String db = createDatabase("dup_case");
        try (Connection c = connect(db); Statement s = c.createStatement()) {
            s.execute(LEGACY_ADMINS_DDL);
            s.execute("INSERT INTO admins (username, password) VALUES ('admin', 'a'), ('Admin', 'b')");
        }

        assertThatThrownBy(() -> flyway(db).migrate()).hasMessageContaining("V2");

        // MySQL DDL is not transactional: V2 is recorded as failed, but it must abort before changing anything.
        for (MigrationInfo info : flyway(db).info().applied()) {
            if ("2".equals(info.getVersion().getVersion())) {
                assertThat(info.getState().isFailed()).isTrue();
            }
        }
        try (Connection c = connect(db); Statement s = c.createStatement()) {
            assertThat(strings(s, "SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                    + "AND TABLE_NAME = 'admins' ORDER BY ORDINAL_POSITION")).containsExactly("id", "password", "username");
            assertThat(strings(s, "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() "
                    + "AND TABLE_NAME = 'auth_audit_events'")).containsExactly("0");
        }
    }

    private static Flyway flyway(String db) {
        return Flyway.configure()
                .dataSource(url(db), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load();
    }

    private static String createDatabase(String name) throws SQLException {
        try (Connection c = connect(MYSQL.getDatabaseName()); Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + name);
            s.execute("CREATE DATABASE " + name);
        }
        return name;
    }

    private static String url(String db) {
        return "jdbc:mysql://" + MYSQL.getHost() + ":" + MYSQL.getMappedPort(3306) + "/" + db;
    }

    private static Connection connect(String db) throws SQLException {
        return DriverManager.getConnection(url(db), MYSQL.getUsername(), MYSQL.getPassword());
    }

    private static List<String> strings(Statement s, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (ResultSet r = s.executeQuery(sql)) {
            while (r.next()) {
                out.add(r.getString(1));
            }
        }
        return out;
    }

    private static List<String> columns(JdbcTemplate jdbc, String table) {
        return jdbc.queryForList("SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                + "AND TABLE_NAME = ? ORDER BY ORDINAL_POSITION", String.class, table);
    }
}
