-- Admin sign-in support. Additive only: no legacy column is dropped or renamed.
-- Fails if duplicate usernames exist (collation utf8mb4_0900_ai_ci is case-insensitive).
-- MySQL DDL is not transactional: the unique key goes first so that duplicates abort V2
-- before anything else is changed.
ALTER TABLE admins
  ADD CONSTRAINT uk_admins_username UNIQUE (username);

ALTER TABLE admins
  ADD COLUMN active boolean NOT NULL DEFAULT TRUE;

CREATE TABLE auth_audit_events (
  id bigint NOT NULL AUTO_INCREMENT,
  event_type varchar(30) NOT NULL,
  username varchar(255) DEFAULT NULL,
  admin_id bigint DEFAULT NULL,
  session_id varchar(36) DEFAULT NULL,
  ip varchar(45) DEFAULT NULL,
  created_at timestamp(6) NOT NULL,
  PRIMARY KEY (id)
);

CREATE INDEX idx_auth_audit_events_created_at ON auth_audit_events (created_at);
