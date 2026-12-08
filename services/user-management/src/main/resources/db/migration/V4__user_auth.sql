-- User portal sign-in (002). Touches only auth_audit_events, which this service created in V2;
-- the legacy users table is not changed (users.username is already unique, see T001).
-- Audit rows now belong to a realm: account_id is the id within the realm given by account_type.
ALTER TABLE auth_audit_events
  RENAME COLUMN admin_id TO account_id;

ALTER TABLE auth_audit_events
  ADD COLUMN account_type varchar(10) NOT NULL DEFAULT 'ADMIN' AFTER account_id;
