# Quickstart: Validating User Portal Login

## Prerequisites
- Everything in [001 quickstart](../001-admin-login/quickstart.md) (Java 25, Docker, Node 20+, pnpm, legacy app stopped, Testcontainers for tests).
- Real DB, read-only, before V3/V4 are written: record the exact `SHOW CREATE TABLE users` and run `SELECT LOWER(TRIM(username)), COUNT(*) FROM users GROUP BY LOWER(TRIM(username)) HAVING COUNT(*) > 1` (must return no rows). Note the distinct `status` values.
- Extra env var: `USER_CORS_ORIGIN` (dev default `http://localhost:5174`).
- Test accounts: one `ACTIVE` and one `INACTIVE` user with known passwords (create in a local/Testcontainers DB; never change real users).

## Run tests (TDD loop)
```bash
cd services/user-management && ./mvnw verify      # unit + MockMvc + Testcontainers; all 001 tests must stay green
cd apps/user-portal && pnpm test && pnpm typecheck && pnpm lint
cd apps/admin-portal && pnpm test                  # regression: admin portal unchanged
```

## Run locally
```bash
cd services/user-management && ./mvnw spring-boot:run
cd apps/user-portal && pnpm dev                    # http://localhost:5174, proxies /portal to the service
```

## Validation scenarios (map to spec)
1. **US1**: An active user signs in at `/login` and lands on `/`. An unknown username and a wrong password show the same Vietnamese message. An inactive user with the correct password sees "Tài khoản chưa được kích hoạt" (403) and no cookie is set. With a wrong password the same inactive user sees the generic message. Empty fields are blocked by the form. **Manual check (SC-001)**: under 10 s from opening `/login` to `/`.
2. **US2**: 5 wrong attempts. The 6th attempt returns 429 with a retry time, even with the correct password. After 15 min (test clock) sign-in works again. While the user portal is locked, `/admin/login` with the same username is not locked, and the reverse also holds.
3. **US3**: Renewal happens past the access TTL. Reloading keeps the session. **SC-004**: 8 h of simulated activity causes no forced re-login. Setting the user `INACTIVE` makes the next `/portal/refresh` return 401 and returns the user to `/login?expired=1`. After the 24 h cap the user must sign in again.
4. **US4**: Sign out, then replay the old access and refresh tokens. Both return 401. Another device keeps working, and an admin session in the same browser keeps working.
5. **US5**: Signed out, opening `/second-page` redirects to `/login?to=/second-page`. A user token on `/admin/me` returns 403, and an admin token on `/portal/me` returns 403. A user refresh token posted to `/admin/refresh`, and an admin one posted to `/portal/refresh`, both return 401. A signed-in user who opens `/login` is sent to `/`.
6. **Security**: No response contains a password hash. Reusing a refresh token revokes the session. With Redis down, `/portal/login` returns 503. Audit rows have `account_type=USER` for user events, and inactive sign-ins are logged as `LOGIN_INACTIVE`.

Contract: [contracts/user-auth.openapi.yaml](contracts/user-auth.openapi.yaml) · Model: [data-model.md](data-model.md) · Decisions: [research.md](research.md)
