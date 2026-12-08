package com.example.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.usermanagement.admin.Admin;
import com.example.usermanagement.admin.AdminRepository;
import com.example.usermanagement.user.User;
import com.example.usermanagement.user.UserRepository;
import com.example.usermanagement.user.UserStatus;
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
 * T008 (001) / T007 (002): Flyway V1–V5 against Testcontainers MySQL only.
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

    /** The legacy users table exactly as found by T001 (002) on the real database. */
    static final String LEGACY_USERS_DDL = """
            CREATE TABLE users (
              id bigint NOT NULL AUTO_INCREMENT,
              created_at datetime(6) NOT NULL,
              dob date DEFAULT NULL,
              name varchar(255) DEFAULT NULL,
              status enum('ACTIVE','INACTIVE') DEFAULT NULL,
              updated_at datetime(6) NOT NULL,
              password varchar(255) DEFAULT NULL,
              username varchar(255) DEFAULT NULL,
              email varchar(255) DEFAULT NULL,
              PRIMARY KEY (id),
              UNIQUE KEY UKr43af9ap4edm43mmtq01oddj6 (username),
              UNIQUE KEY UK6dotkott2kjsp8vw4d0m25fb7 (email)
            )""";

    static final List<String> LEGACY_USERS_COLUMNS = List.of("id", "created_at", "dob", "name", "status", "updated_at",
            "password", "username", "email");

    static final List<String> USERS_COLUMNS_AT_V5 = List.of("id", "created_at", "dob", "name", "status", "updated_at",
            "password", "username", "email", "email_verified");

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

    @Autowired
    UserRepository users;

    // (a) fresh database: V1–V4 run, Hibernate validate passed (context started)
    @Test
    void freshDatabaseGetsV1ToV5AndPassesHibernateValidation() {
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank", String.class);
        assertThat(versions).containsExactly("1", "2", "3", "4", "5");
        assertThat(columns(jdbc, "admins")).containsExactly("id", "password", "username", "active");
        assertThat(columns(jdbc, "auth_audit_events")).containsExactly("id", "event_type", "username", "account_id",
                "account_type", "session_id", "ip", "created_at");
        // V3 reproduces the legacy users table (data-model.md users.*), column order and unique keys included.
        // V5 appends email_verified after the legacy columns.
        assertThat(columns(jdbc, "users")).containsExactlyElementsOf(USERS_COLUMNS_AT_V5);
        assertThat(jdbc.queryForList("SELECT CONCAT(INDEX_NAME, ':', COLUMN_NAME) FROM information_schema.STATISTICS "
                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users' AND NON_UNIQUE = 0 ORDER BY INDEX_NAME",
                String.class)).containsExactly("PRIMARY:id", "UK6dotkott2kjsp8vw4d0m25fb7:email",
                "UKr43af9ap4edm43mmtq01oddj6:username");
        assertThat(jdbc.queryForObject("SELECT COLUMN_TYPE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = "
                + "DATABASE() AND TABLE_NAME = 'users' AND COLUMN_NAME = 'status'", String.class))
                .isEqualTo("enum('ACTIVE','INACTIVE')");
    }

    @Test
    void repositoryFindsUserByTrimmedCaseInsensitiveUsername() {
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, name, status) "
                + "VALUES (NOW(6), NOW(6), 'MixedUser', '$2a$10$hash', 'Mixed', 'ACTIVE')");
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password, status) "
                + "VALUES (NOW(6), NOW(6), 'pending', '$2a$10$hash', 'INACTIVE')");
        jdbc.update("INSERT INTO users (created_at, updated_at, username, password) "
                + "VALUES (NOW(6), NOW(6), 'nostatus', '$2a$10$hash')");

        User found = users.findByNormalizedUsername("  mixeduser ").orElseThrow();
        assertThat(found.getUsername()).isEqualTo("MixedUser");
        assertThat(found.getName()).isEqualTo("Mixed");
        assertThat(found.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(found.toString()).doesNotContain("$2a$");
        assertThat(users.findByNormalizedUsername("pending").orElseThrow().getStatus()).isEqualTo(UserStatus.INACTIVE);
        assertThat(users.findByNormalizedUsername("nostatus").orElseThrow().getStatus()).isNull();
        assertThat(users.findByNormalizedUsername("other")).isEmpty();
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
            s.execute(LEGACY_USERS_DDL);
            s.execute("INSERT INTO admins (username, password) VALUES ('admin', '$2a$10$legacyhash')");
        }

        flyway(db).migrate();

        try (Connection c = connect(db); Statement s = c.createStatement()) {
            List<String> history = strings(s, "SELECT CONCAT(version, ':', type) FROM flyway_schema_history ORDER BY installed_rank");
            assertThat(history).containsExactly("1:BASELINE", "2:SQL", "3:SQL", "4:SQL", "5:SQL");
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

    // (b2, 002) the real database today: baseline + V2 applied, legacy users rows, admin audit rows.
    // V3 must leave users untouched; V4 renames admin_id and tags existing audit rows as ADMIN.
    @Test
    void databaseAtV2KeepsUsersAndUpgradesAuditEvents() throws Exception {
        String db = createDatabase("at_v2_case");
        try (Connection c = connect(db); Statement s = c.createStatement()) {
            s.execute(LEGACY_ADMINS_DDL);
            s.execute(LEGACY_USERS_DDL);
            s.execute("INSERT INTO admins (username, password) VALUES ('admin', '$2a$10$legacyhash')");
            s.execute("INSERT INTO users (created_at, updated_at, username, password, name, email, status) VALUES "
                    + "('2025-01-01 00:00:00', '2025-01-02 00:00:00', 'alice', '$2a$10$userhash', 'Alice', "
                    + "'alice@example.com', 'ACTIVE')");
        }
        Flyway.configure().dataSource(url(db), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").baselineOnMigrate(true).baselineVersion("1")
                .target("2").load().migrate();
        try (Connection c = connect(db); Statement s = c.createStatement()) {
            s.execute("INSERT INTO auth_audit_events (event_type, username, admin_id, created_at) "
                    + "VALUES ('LOGIN_SUCCESS', 'admin', 1, NOW(6))");
        }

        flyway(db).migrate();

        try (Connection c = connect(db); Statement s = c.createStatement()) {
            assertThat(strings(s, "SELECT CONCAT(version, ':', type) FROM flyway_schema_history ORDER BY installed_rank"))
                    .containsExactly("1:BASELINE", "2:SQL", "3:SQL", "4:SQL", "5:SQL");
            assertThat(strings(s, "SELECT CONCAT_WS('|', username, password, name, email, status, created_at, updated_at) "
                    + "FROM users")).containsExactly(
                    "alice|$2a$10$userhash|Alice|alice@example.com|ACTIVE|2025-01-01 00:00:00.000000|2025-01-02 00:00:00.000000");
            assertThat(strings(s, "SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                    + "AND TABLE_NAME = 'users' ORDER BY ORDINAL_POSITION")).containsExactlyElementsOf(USERS_COLUMNS_AT_V5);
            assertThat(strings(s, "SELECT CONCAT_WS('|', event_type, username, account_id, account_type) "
                    + "FROM auth_audit_events")).containsExactly("LOGIN_SUCCESS|admin|1|ADMIN");
        }
    }

    // (003) V5 marks every pre-existing user as verified; later inserts default to not verified.
    @Test
    void v5MarksExistingUsersVerifiedAndDefaultsNewOnesToUnverified() throws Exception {
        String db = createDatabase("at_v4_case");
        try (Connection c = connect(db); Statement s = c.createStatement()) {
            s.execute(LEGACY_ADMINS_DDL);
            s.execute(LEGACY_USERS_DDL);
        }
        Flyway.configure().dataSource(url(db), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").baselineOnMigrate(true).baselineVersion("1")
                .target("4").load().migrate();
        try (Connection c = connect(db); Statement s = c.createStatement()) {
            s.execute("INSERT INTO users (created_at, updated_at, username, password, status) VALUES "
                    + "(NOW(6), NOW(6), 'active_user', 'h', 'ACTIVE'), (NOW(6), NOW(6), 'inactive_user', 'h', 'INACTIVE')");
        }

        flyway(db).migrate();

        try (Connection c = connect(db); Statement s = c.createStatement()) {
            assertThat(strings(s, "SELECT CONCAT(username, '|', email_verified) FROM users ORDER BY username"))
                    .containsExactly("active_user|1", "inactive_user|1");
            s.execute("INSERT INTO users (created_at, updated_at, username, password) VALUES (NOW(6), NOW(6), 'later', 'h')");
            assertThat(strings(s, "SELECT email_verified FROM users WHERE username = 'later'")).containsExactly("0");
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
