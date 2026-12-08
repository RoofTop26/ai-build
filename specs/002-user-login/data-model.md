# Data Model: User Portal Login

Extends [001 data model](../001-admin-login/data-model.md). Only additions and changes are listed.

## MySQL

Flyway: `V3__legacy_users_baseline.sql` (`CREATE TABLE IF NOT EXISTS users`, exact legacy schema; no-op on the real DB), `V4__user_auth.sql` (audit changes; unique key on `users.username` only if inspection shows it is missing).

### users (existing legacy table, reused unchanged)
| Column | Type (to be confirmed by inspection, research U6) | Rules |
|--------|------|-------|
| id | BIGINT PK auto-increment | `sub` of user tokens |
| username | VARCHAR(255), unique (legacy) | matched on `LOWER(TRIM(username))`; NULL never signs in |
| password | VARCHAR(255) NULL | BCrypt hash; NULL never signs in; never serialized; input ≤ 72 bytes UTF-8 |
| name | VARCHAR(255) | returned in `UserProfile` |
| email | VARCHAR(255), unique (legacy) | not used by this feature |
| dob | DATE | not used by this feature |
| status | `ACTIVE` / `INACTIVE` (varchar or enum) | only `ACTIVE` may sign in or renew; anything else = not activated |
| created_at, updated_at | DATETIME(6) | not used by this feature; not written |

The entity maps `id`, `username`, `password`, `name`, `status` (read-only use). No column is added, dropped or renamed.

### auth_audit_events (changed in V4)
| Column | Change |
|--------|--------|
| admin_id → **account_id** | renamed; id within the realm given by `account_type` |
| **account_type** | added, `VARCHAR(10) NOT NULL DEFAULT 'ADMIN'`, values `ADMIN` / `USER`; existing rows are admin events |
| event_type | adds `LOGIN_INACTIVE` (correct password, account not active) |

## Redis
| Key | Value | TTL |
|-----|-------|-----|
| `user-login:fail:<username>` | integer count | 15 min |
| `user-login:lock:<username>` | lock flag | 15 min |
| `revoked:sid:<sid>`, `revoked:jti:<jti>` | shared with admin (sid/jti are random UUIDs) | as 001 |

Admin keys `admin-login:*` are unchanged; the two portals never share a counter.

## Token claims
- Access: `sub` (user id), `role=USER`, `sid`, `jti`, `typ=access`, `iat`, `exp` (15 min).
- Refresh: `sub`, **`role`** (new, for both realms), `sid`, `jti`, `typ=refresh`, `iat`, `exp` (24 h from login, constant). Refresh endpoints reject a token whose `role` is not their realm's.

## State transitions
- Sign-in outcome for a user: `locked → 429` (checked first); `unknown | wrong password | NULL password → 401 generic` (counts as failure); `correct password + not ACTIVE → 403 inactive` (resets counter, no session); `correct password + ACTIVE → session`.
- Session: as 001. Renewal is refused and the session revoked when the user is no longer `ACTIVE`.

## Client state (user-portal Pinia)
`user {id, username, name, role: 'USER'}`, `accessToken` (memory only), `status: anonymous | refreshing | authenticated`, `expiresAt`. Login error kinds: `invalid | inactive | locked | unavailable | bad-request`.
