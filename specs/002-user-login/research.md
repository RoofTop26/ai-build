# Research: User Portal Login

Baseline: every decision of [001 research](../001-admin-login/research.md) (R1–R11) applies unless changed below. This file records only what is new or different for the user portal.

## U1. Reuse strategy (backend)
- **Decision**: Generalize the 001 auth code in place instead of copying it. Introduce an `AccountRealm` enum (`ADMIN`, `USER`) that carries everything that differs between portals: role, lockout key prefix, refresh cookie name and path, required `X-Requested-With` value, and whether an inactive account is revealed after a correct password. `AuthService`, `TokenService`, `LoginAttemptService`, `RefreshCookieFactory`, `JwtAuthenticationFilter` and `SessionRevocationService` work for both realms. Accounts are read through a small `AccountDirectory` port (`findByNormalizedUsername`, `findById`) with two adapters: admins (existing `AdminRepository`) and users (new `UserRepository`). `AdminAuthController` keeps its contract; a new `UserAuthController` maps `/portal/login|refresh|logout|me`. Shared response building (token pair → cookie + body) moves to one helper used by both controllers.
- **Rationale**: "Reuse 001 code as much as possible" (spec Assumptions) and one service (constitution II). A realm value keeps the two portals' differences explicit and testable, so all 001 tests keep guarding the admin behavior.
- **Alternatives**: Copy the auth package for users (two copies to maintain, divergence risk); a single "account" table merging admins and users (changes legacy data, rejected by spec).

## U2. Token claims and session separation
- **Decision**: Access token `role` = `USER` for user sessions. Refresh tokens now also carry `role`, and `/admin/refresh` accepts only `role=ADMIN`, `/portal/refresh` only `role=USER`. `sub` is the account id within its realm; the pair (`role`, `sub`) identifies the account. The principal becomes `AccountPrincipal(accountId, role, sessionId)` (replaces `AdminPrincipal`). Security rules: `/portal/login`, `/portal/refresh` public; `/portal/**` `hasRole('USER')`; `/admin/**` unchanged (`hasRole('ADMIN')`).
- **Rationale**: US5 scenarios 4–5 and FR-014: a session of one portal is never accepted by the other, even when a token is replayed by hand (cookie paths alone only stop the browser from sending it). Admin and user ids overlap, so the role must travel with the id.
- **Transition**: refresh tokens issued by 001 have no `role` and are rejected after deploy; admins sign in once more. Acceptable because 001 is not yet in production.
- **Alternatives**: Separate signing keys per realm (more secrets to manage, same effect as a checked claim).

## U3. Inactive users (clarification 2026-12-08)
- **Decision**: For realm `USER`, the password is checked first with the usual single BCrypt comparison. Wrong password or unknown username → 401 generic error (as 001). Correct password and `status <> 'ACTIVE'` → **403** `{"error":"Tài khoản chưa được kích hoạt"}`, no session. That attempt clears the failure counter (the caller proved knowledge of the password, so a legitimate unverified user is not locked out by retrying) and is audited as `LOGIN_INACTIVE`. The lock check still runs first, so a locked identifier gets 429 even with the correct password. Realm `ADMIN` keeps 001 behavior (inactive = generic 401).
- **Rationale**: Clarification answer A; matches the legacy 403 status and message; inactive status is never revealed without the correct password. Timing is unchanged (one BCrypt comparison on every path).
- **Status values**: only `ACTIVE` may sign in; `INACTIVE`, `NULL` or any other value is treated as not activated. Accounts with a `NULL` password (legacy admin-created users) can never sign in and always get the generic 401.
- **Alternatives**: Same generic 401 (option B, rejected by user); resend-verification hint (option C, out of scope).

## U4. Lockout keys
- **Decision**: Same Lua scripts and limits as 001 (5 attempts, 15 min, fail closed), with keys `user-login:fail:<username>` and `user-login:lock:<username>` for realm `USER`; admin keys unchanged (`admin-login:*`).
- **Rationale**: Constitution III ("login limiter is keyed per role"), US2 scenario 5 (portals do not lock each other).

## U5. Refresh cookie and CSRF guard
- **Decision**: Cookie `user_refresh`, `HttpOnly; Secure; SameSite=Strict; Path=/portal`. `/portal/refresh` requires `X-Requested-With: user-portal`. Admin cookie `admin_refresh` / `Path=/admin` unchanged. A browser signed in to both portals holds two independent cookies, so signing out of one does not end the other (edge case in spec).
- **CORS**: `auth.cors.allowed-origin` becomes `auth.cors.allowed-origins` (list) from `ADMIN_CORS_ORIGIN` and `USER_CORS_ORIGIN` (default `http://localhost:5174`); still no wildcard, credentials allowed only for those origins.

## U6. Legacy `users` table and migrations
- **Decision**: Reuse the legacy `users` table as-is (no column dropped, renamed or added). `V3__legacy_users_baseline.sql` uses `CREATE TABLE IF NOT EXISTS users (...)` with the exact legacy schema: it is a no-op on the real database and creates the table on empty databases (Testcontainers). The exact column names and types (Hibernate naming: `created_at`/`updated_at`; `status` as `varchar` or MySQL `enum`; nullability; existing unique keys on `username`/`email`; collation) are **confirmed by a read-only inspection task before V3 is written**, as T007 did for `admins`. The JPA `User` entity maps only the columns it needs and runs under `ddl-auto=validate`.
- **Duplicate check**: if inspection shows no unique key on `username`, V4 adds `uk_users_username` first (same pattern as 001 V2); a `LOWER(TRIM(username))` duplicate query must return no rows before first start.
- **Rationale**: Spec Assumptions (existing accounts reused unchanged); 001 R10 pattern.
- **Inspection result (T001, 2026-12-08, MySQL 8.4.11, read-only)**: `SHOW CREATE TABLE users` gives the following, in column order:
  - `id bigint NOT NULL AUTO_INCREMENT` (PK)
  - `created_at datetime(6) NOT NULL`
  - `dob date NULL`
  - `name varchar(255) NULL`
  - `status enum('ACTIVE','INACTIVE') NULL`
  - `updated_at datetime(6) NOT NULL`
  - `password varchar(255) NULL`
  - `username varchar(255) NULL`
  - `email varchar(255) NULL`

  Existing keys:
  - `UNIQUE KEY UKr43af9ap4edm43mmtq01oddj6 (username)`
  - `UNIQUE KEY UK6dotkott2kjsp8vw4d0m25fb7 (email)`

  Table and string columns use collation `utf8mb4_0900_ai_ci` (case-insensitive). Data: 3 rows.
  - No duplicates, either exact or on `LOWER(TRIM(username))`.
  - No NULL `username` or `password`, and no untrimmed usernames. The longest username is 13 characters.
  - Every password is BCrypt (`$2…`).
  - `status`: 3 `ACTIVE`, 0 `INACTIVE`, 0 NULL. 2 rows have NULL `email`.
  - No username exists in both `users` and `admins`.

  `flyway_schema_history` holds V1 (baseline) and V2. sql_mode includes `ANSI_QUOTES`.

  Consequences:
  - V4 adds **no** unique key, because the legacy one already exists (T007 case (c) does not apply).
  - V3 reproduces this schema, column order and both unique keys included.
  - `status` is a MySQL `ENUM`, so the entity must map it in a way `ddl-auto=validate` accepts.
  - Tests that seed `users` must set `created_at` and `updated_at`.
  - An `INACTIVE` user and a user who also exists in `admins` exist only in test data (Testcontainers).
- **Alternatives**: Baseline the real DB at a higher version (would also skip future migrations for fresh databases incorrectly); new `user_accounts` table (rejected by spec).

## U7. Audit events
- **Decision**: Keep the single `auth_audit_events` table. `V4__user_auth.sql` renames `admin_id` → `account_id` and adds `account_type VARCHAR(10) NOT NULL DEFAULT 'ADMIN'` (`ADMIN` | `USER`); existing rows remain admin events. New event type `LOGIN_INACTIVE`. `AuditService.record` takes the realm.
- **Rationale**: FR-017 (user events distinguishable from admin events) with one writer and one table. `auth_audit_events` was created by this service (001 V2), so renaming its column is not a legacy-data change.
- **Alternatives**: A second `user_id` column (sparse, two ids to query); a separate table (duplicates the writer).

## U8. Frontend reuse
- **Decision**: Port the 001 admin-portal auth files into `apps/user-portal` with the smallest changes: `stores/auth.ts`, `utils/api.ts`, `plugins/1.router/guards.ts`, `pages/login.vue`, `layouts/components/UserProfile.vue`, plus the 001 test suite and test support (`vitest.config.ts`, `tests/support/*`). Differences: `/portal/*` paths, `X-Requested-With: user-portal`, profile type `UserProfile` (`role: 'USER'`), `isUser` check in the guard, and a new `inactive` login error kind for 403 on `/portal/login`. `apiFetch` does not run the forbidden handler for auth endpoints (a 403 from login is a sign-in error, not a lost session). Dev server: port 5174, proxy `/portal` → service.
- **Rationale**: Constitution IV says the portals share no runtime code except through an explicit shared package. The ported files total about 650 lines. A shared package would need a pnpm workspace across two independent Vuexy apps with separate lockfiles and Docker builds, which is more change than the code it would save (constitution V). Backend reuse (U1) carries the real logic.
- **Alternatives**: `packages/auth-client` shared by both portals (deferred; worth doing when a third auth feature touches both portals).
- **Baseline commit**: `apps/user-portal` is currently untracked (a raw Vuexy copy). It is committed unchanged first, so the feature's diff shows only the login work.

## U9. Login page
- **Decision**: Same Vuexy auth-v2 login page as the admin portal (`reference/vuexy-full`): username + password fields, show/hide password, submit with loading state. Remember-me, social login, "create account" and "forgot password" links are removed. Vietnamese labels and messages identical to 001, plus the inactive message. After sign-in: `?to=` target or `/` (existing `pages/index.vue`).
