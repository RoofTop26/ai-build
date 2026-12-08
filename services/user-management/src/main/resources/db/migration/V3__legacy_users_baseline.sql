-- Legacy users table exactly as it exists in the shared database (confirmed by 002 T001, 2026-12-08).
-- IF NOT EXISTS: a no-op on the existing database (the table is reused unchanged); it only creates the
-- table on empty databases (e.g. Testcontainers). Column order and unique key names match the legacy table.
-- The server runs with ANSI_QUOTES: use unquoted identifiers and single-quoted strings only.
CREATE TABLE IF NOT EXISTS users (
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
);
