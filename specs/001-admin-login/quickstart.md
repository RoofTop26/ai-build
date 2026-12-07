# Quickstart: Validating Admin Login

## Prerequisites
- Real DB: the service points at the existing Aiven `defaultdb` (SSL) via `services/user-management/.env`; tests use Testcontainers only. Before first start run `SELECT username, COUNT(*) FROM admins GROUP BY LOWER(TRIM(username)) HAVING COUNT(*) > 1` (must return no rows, V2 adds a unique key).
- **Legacy app stopped**: confirm the old user-management-system is not running against `defaultdb` (its `POST /admin/admins` is public); it must stay off while the new service is used.
- Java 25, Docker (Testcontainers + local MySQL/Redis), Node 20+, pnpm
- Env vars for the service: `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`, `REDIS_HOST`, `REDIS_PORT`, `JWT_SECRET` (≥ 32 bytes), `ADMIN_CORS_ORIGIN`; dev only: `ADMIN_USERNAME`, `ADMIN_PASSWORD`
- Run with Spring profile `dev` and `ADMIN_USERNAME` / `ADMIN_PASSWORD` set: the app creates the first admin on startup only if `admins` is empty (not run in production). Against the real `defaultdb` the table already has legacy admins, so nothing is created: sign in with an existing legacy admin; the bootstrap is effectively for empty/local databases

## Run tests (TDD loop)
```bash
cd services/user-management && ./mvnw verify      # unit + MockMvc + Testcontainers
cd apps/admin-portal && pnpm test && pnpm typecheck && pnpm lint
```

## Run locally
```bash
cd services/user-management && ./mvnw spring-boot:run
cd apps/admin-portal && pnpm dev
```

## Validation scenarios (map to spec)
1. **US1** — Sign in with valid admin at `/login` → lands on dashboard. Wrong username and wrong password show the identical Vietnamese message. **Manual timing check (SC-001)**: with a stopwatch, from opening `/login` to the dashboard must be < 10 s.
2. **US2** — 5 wrong attempts → 6th (even correct) returns 429 with retry time; passes again after 15 min (test clock) and counter resets.
3. **US3** — Wait past access TTL (test clock) while active → no re-login; **SC-004**: simulated clock over 8 h of activity with renewals → zero forced re-logins; reload page → still signed in; after 24 h cap → redirected to login with notice.
4. **US4** — Sign out → replay old access and refresh tokens → both 401; another device's session still works.
5. **US5** — Signed out, open `/dashboard` → redirected to `/login?to=/dashboard`; non-admin token → 403; signed-in admin opening `/login` → dashboard.
6. **Bootstrap** — With profile `dev` and empty `admins`: startup creates one admin (BCrypt hash, username normalized); restart creates no second; missing env vars → warning, none created; profile `prod`/default → bean absent, nothing created.
7. **Security** — Responses never contain a password hash; refresh-token reuse revokes the session; Redis down → login returns 503 (fail closed).

Contract: [contracts/admin-auth.openapi.yaml](contracts/admin-auth.openapi.yaml) · Model: [data-model.md](data-model.md)
