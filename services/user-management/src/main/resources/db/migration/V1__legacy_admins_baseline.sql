-- Legacy admins table exactly as it exists in the shared database (confirmed by T007, 2026-12-07).
-- On the existing database this version is the Flyway baseline and is NOT executed;
-- it only runs on empty databases (e.g. Testcontainers).
-- The server runs with ANSI_QUOTES: use unquoted identifiers and single-quoted strings only.
CREATE TABLE admins (
  id bigint NOT NULL AUTO_INCREMENT,
  password varchar(255) DEFAULT NULL,
  username varchar(255) DEFAULT NULL,
  PRIMARY KEY (id)
);
