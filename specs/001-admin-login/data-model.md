# Data Model: Admin Portal Login

## MySQL (Flyway: `V1__legacy_admins_baseline.sql` = current legacy schema; `V2__admin_auth.sql` = `admins.active`, unique `admins.username`, `auth_audit_events`)

### admins (existing legacy table, reused)
| Column | Type | Rules |
|--------|------|-------|
| id | BIGINT PK auto-increment | existing |
| username | VARCHAR(255) NULL (confirmed T007; collation utf8mb4_0900_ai_ci) | existing; **V2 adds UNIQUE**; matched on `LOWER(TRIM(username))`; collation recorded in T007 |
| password | VARCHAR(255) NULL (confirmed T007) | existing; BCrypt hash; never serialized to clients; plaintext input ≤ 72 bytes UTF-8 |
| active | BOOLEAN NOT NULL DEFAULT TRUE | **added in V2**; inactive = treated as invalid credentials |
Confirmed by T007 (2026-12-07, MySQL 8.4.11): `id BIGINT NOT NULL AUTO_INCREMENT PK`, `password`/`username` `VARCHAR(255) DEFAULT NULL`, no unique index, no duplicates, collation `utf8mb4_0900_ai_ci` (case-insensitive). Nullability is kept as-is; rows with NULL username/password can never sign in. Server runs with `ANSI_QUOTES`: migrations use single quotes for strings only. No role column: every `admins` row has role ADMIN. No existing column is dropped or renamed. `created_at`/`updated_at` are not added.

### auth_audit_events
| Column | Type | Rules |
|--------|------|-------|
| id | BIGINT PK | |
| event_type | VARCHAR(30) | LOGIN_SUCCESS, LOGIN_FAILURE, LOCKED, REFRESH_FAILURE, REFRESH_REUSE, LOGOUT |
| username | VARCHAR(255) NULL | attempted identifier (normalized) |
| admin_id | BIGINT NULL | |
| session_id | VARCHAR(36) NULL | |
| ip | VARCHAR(45) NULL | |
| created_at | TIMESTAMP | indexed |
No passwords or tokens stored.

## Redis (ephemeral)
| Key | Value | TTL |
|-----|-------|-----|
| `admin-login:fail:<username>` | integer count | 15 min, refreshed on failure |
| `admin-login:lock:<username>` | lock flag | 15 min |
| `revoked:sid:<sid>` | 1 | 24 h (max session life) |
| `revoked:jti:<jti>` | rotation timestamp (epoch ms) of the used refresh token | remaining refresh life |

## Token claims (not persisted)
- Access: `sub`, `role`, `sid`, `jti`, `typ=access`, `iat`, `exp` (15 min)
- Refresh: `sub`, `sid`, `jti`, `typ=refresh`, `iat`, `exp` (24 h from login, constant across rotations)

## State transitions
- Account attempts: `clean → counting (1..4) → locked (5) → clean` (on TTL expiry or successful login).
- Session: `active → renewed (rotation) → active`; `active|renewed → revoked` (logout, or refresh reuse more than 10 s after rotation) or `→ expired`. Reuse within 10 s of rotation → request refused, session stays active.

## Client state (Pinia)
`user {id, username, role}`, `accessToken` (memory only), `status: anonymous | refreshing | authenticated`, `expiresAt`.
