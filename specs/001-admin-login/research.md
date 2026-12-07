# Research: Admin Portal Login

## R1. Token model
- **Decision**: Access token = JWT (HS256 via jjwt, key ≥ 256 bit from `JWT_SECRET`), TTL 15 min, claims `sub`=admin id, `role`=ADMIN (constant: every row in `admins` is an admin), `sid`, `jti`, `typ=access`. Refresh token = JWT, TTL 24 h absolute from login, claims `sid`, `jti`, `typ=refresh`; rotated on every use.
- **Rationale**: Short access TTL bounds exposure; `typ` claim prevents using refresh/other tokens as access tokens (constitution III). 24 h absolute cap matches spec assumption.
- **Alternatives**: Opaque tokens in DB (extra lookups on every request); long-lived access token as in legacy (no revoke) — rejected.

## R2. Refresh rotation and reuse detection
- **Decision**: Each refresh call revokes the presented refresh `jti` (Redis, TTL = remaining life) and issues a new pair with the same `sid`. Presenting an already-revoked refresh `jti` revokes the whole `sid`, except within the 10 s grace window after its rotation (R8), where the request gets 401 and the session is kept.
- **Rationale**: Stolen refresh tokens become detectable; only Redis revoked-list needed (as requested), no token table.
- **Alternatives**: Non-rotating refresh (replayable); allow-list in MySQL (heavier).

## R3. Logout / revocation
- **Decision**: Logout writes `revoked:sid:<sid>` to Redis with TTL = max session life. The JWT filter rejects any access token whose `sid` is revoked; refresh rejects revoked `sid`/`jti`. Redis unavailable → reject (fail closed).
- **Rationale**: Satisfies "old session unusable" (FR-012) immediately, including access tokens still within TTL.
- **Alternatives**: Wait for access TTL to expire (violates spec).

## R4. Client token storage
- **Decision**: Access token only in Pinia memory. Refresh token in an `HttpOnly; Secure; SameSite=Strict; Path=/admin` cookie. On page load the store calls `/admin/refresh` to restore the session.
- **Cross-origin**: the client calls the API with `credentials: 'include'` and sends `X-Requested-With: admin-portal` on `/admin/refresh`; CORS allows credentials for `ADMIN_CORS_ORIGIN` only (no wildcard). Assumes portal and API are same-site (dev: `localhost:5173` and `localhost:8080` are same-site); a cross-site deployment would need a different cookie policy.
- **Rationale**: Removes legacy `localStorage` XSS exposure; SameSite=Strict plus a custom header requirement on refresh/logout mitigates CSRF.
- **Alternatives**: localStorage (XSS), both tokens in cookies (CSRF surface on all APIs).

## R5. Lockout
- **Decision**: Redis key `admin-login:fail:<normalized username>` incremented on failure; at 5 failures set `admin-login:lock:<username>` with 15 min TTL; success deletes counters. Applies to unknown usernames identically. Locked response: HTTP 429 + `Retry-After`, even with correct password. Counter increments atomically (Lua/`INCR` + `EXPIRE`) so concurrent submits cannot bypass the limit.
- **Rationale**: Matches FR-004–006; per-role key prefix fixes legacy shared-key issue; fail closed on Redis error.
- **Alternatives**: Per-IP only (shared NAT, bypassable); permanent lock (DoS risk).

## R6. Anti-enumeration
- **Decision**: Unknown username, wrong password and deactivated account all return 401 `{"error":"Tên đăng nhập hoặc mật khẩu không đúng"}` (Vietnamese UI language); for unknown usernames a BCrypt check against a dummy hash equalizes timing.
- **Password length**: BCrypt only uses 72 bytes and recent Spring Security versions reject longer input; `password` is validated as ≤ 72 bytes (UTF-8) and longer input returns 400, never 500. Verify the exact encoder behavior on the pinned Spring Security version in tests.
- **Rationale**: FR-003, SC-002.

## R7. Spring Security setup
- **Decision**: Stateless `SecurityFilterChain`; `/admin/login`, `/admin/refresh` permitAll; everything under `/admin/**` requires `hasRole('ADMIN')`; `JwtAuthenticationFilter` before `UsernamePasswordAuthenticationFilter`; 401/403 via custom entry point/handler returning the standard error JSON; CORS origin from config.
- **Rationale**: Constitution II; replaces the legacy hand-written filter.

## R8. Frontend renewal (no cross-tab sync)
- **Decision**: API client schedules a silent refresh ~60 s before access expiry and also retries once on 401; concurrent calls inside one tab share one in-flight refresh promise. No BroadcastChannel / Web Locks. Because the refresh cookie is shared by all tabs, two tabs may rotate at nearly the same time; the server therefore tolerates reuse of a just-rotated refresh `jti` within a 10 s grace window (answers 401 without revoking the session), and the client retries a failed refresh once after ~500 ms so it picks up the cookie the other tab just received. Reuse outside the grace window revokes the session (R2). A sign-out in one tab is noticed by other tabs on their next server call or renewal.
- **Rationale**: Keeps the client simple (user decision) while avoiding false session kills from legitimate multi-tab use.
- **Alternatives**: BroadcastChannel + Web Lock (dropped by user); no grace window (multi-tab users would be logged out randomly).

## R9. Route guard
- **Decision**: Global `beforeEach`: routes default to `requiresAuth`; the login route is `public`. If no in-memory session, attempt one silent refresh before deciding; non-admin role → denied page/login; authenticated admin visiting `/login` → dashboard; original target kept in `?to=`.
- **Rationale**: FR-013/014, US5.

## R10. Data, migrations and audit
- **Decision**: The service uses the existing database (`defaultdb`, Aiven, SSL required). The legacy `admins` table (`id`, `username`, `password`) is reused: no column is dropped or renamed and no new `admins` table is created; no `role` column (rows of `admins` are ADMIN). Flyway runs with `baseline-on-migrate=true` and `baseline-version=1`: `V1__legacy_admins_baseline.sql` reproduces the current legacy `admins` schema (used for fresh databases such as Testcontainers; skipped as baseline on the real DB), `V2__admin_auth.sql` adds `admins.active BOOLEAN NOT NULL DEFAULT TRUE`, a unique constraint on `admins.username`, and creates `auth_audit_events`. V2 fails if duplicate usernames exist in the real data (legacy had no DB-level uniqueness); the duplicate check must be run before first start.
- **Rationale**: Reuse existing accounts and hashes (BCrypt, same encoder) without destructive changes.
- **Alternatives**: New `admin_accounts` table / separate schema (rejected by user).
- **First admin (dev only)**: `DevAdminBootstrap` (`@Profile("dev")`, `ApplicationRunner`): if `admins` is empty, creates one from env vars `ADMIN_USERNAME` and `ADMIN_PASSWORD` (BCrypt). Missing/blank var → warning, nothing created; never overwrites; never logs the password; not registered under other profiles (production: no admin created, no public creation endpoint). Base package: `com.example.usermanagement`.
- **Username matching**: lookups use `LOWER(TRIM(username))`; T007 records the column collation, and the duplicate check uses the same expression so V2's unique key and the lookup agree.
- **Precondition**: App cũ phải tắt khi dùng service mới (vì POST /admin/admins công khai).
- **T007 result (2026-12-07)**: confirmed legacy schema `id bigint NOT NULL AUTO_INCREMENT`, `password varchar(255) NULL`, `username varchar(255) NULL`, PK only; collation `utf8mb4_0900_ai_ci`; 1 row, 0 duplicates (exact and `LOWER(TRIM())`), 0 NULLs; no `flyway_schema_history`. V1 reproduces this exactly. V2 adds the unique key before anything else: MySQL DDL is not transactional, so with duplicates V2 aborts with no partial change (history then holds a failed V2 row that needs `flyway repair` after the data is fixed).

## R11. Testing approach
- **Decision**: Testcontainers MySQL + Redis for integration tests (the real Aiven database is never touched by tests); clock injected into `TokenService` for expiry tests; Vitest with mocked fetch for portal; Mailgun not involved.
