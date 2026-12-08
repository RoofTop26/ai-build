# Validation: User Portal Login (002)

Date: 2026-12-08 · Branch `002-user-login` · Runs [quickstart.md](quickstart.md).

## Environment

The real database was **not** used. Running the service with `.env` would apply V3/V4 to it, and the real database
is read-only for this work. Instead:

- MySQL 8.4 and Redis 7 in throwaway Docker containers. They were removed afterwards.
- The service jar ran with `ENV_FILE` pointing at a missing file, so `.env` was not loaded. Its `DB_*` and `REDIS_*`
  variables pointed at those containers. The startup log confirmed the JDBC URL `127.0.0.1:3307`.
- Flyway applied V1 to V4 to the empty database.
- Profile `dev` created the admin `shared`.
- Seeded users: `alice` (ACTIVE), `pending` (INACTIVE), `shared` (ACTIVE, same name as the admin).

## Automated suites

| Suite | Result |
|---|---|
| `services/user-management`: `./mvnw clean verify`, unit + MockMvc | 109 / 109 pass |
| `services/user-management`: `*IT` (Testcontainers), all 001 ITs included | 51 / 51 pass |
| `apps/user-portal`: `pnpm test` | 58 / 58 pass |
| `apps/user-portal`: `pnpm lint:check`, `pnpm typecheck` | pass |
| `apps/admin-portal`: `pnpm test` (regression) | 50 / 50 pass |

`TimingParityIT` asserts that the median response times of an unknown username, a wrong password, and an inactive
account with a wrong password on `/portal/login` differ by less than 50 ms (SC-002, analyze A1).

## Quickstart scenarios against the local stack

The script [`qs002-scenarios.sh`](qs002-scenarios.sh) ran 41 checks with curl: **41 passed, 0 failed**.

| # | Scenario | Result |
|---|---|---|
| 1 | US1 | Pass |
| 2 | US2 | Pass |
| 3 | US3 | Pass |
| 4 | US4 | Pass |
| 5 | US5 | Pass |
| 6 | Security | Pass |

**1. US1 (sign-in)**

- Active user signs in and gets role `USER`.
- `" ALICE "` signs in to `alice`.
- Unknown username and wrong password give the same body.
- Inactive user with the correct password gets 403 "Tài khoản chưa được kích hoạt" and no cookie.
- Inactive user with a wrong password gets the generic body.
- Empty fields get 400.

**2. US2 (lockout)**

- After 5 failures, the 6th attempt gets 429 with `Retry-After: 900` and the message "… sau 15 phút", even with the
  correct password.
- The admin portal stays open for the same username, and the reverse also holds.
- Sign-in works again after the lock is gone. The 15-minute expiry uses the test clock in `UserLockoutIT` and
  `LoginAttemptServiceTest`.

**3. US3 (renewal)**

- The cookie is `HttpOnly` with `Path=/portal`.
- Refresh without `X-Requested-With: user-portal` gets 401.
- Refresh rotates the cookie.
- Reuse within 10 s gets 401 and keeps the session.
- After the user is set to INACTIVE, refresh gets 401, the cookie is cleared, and the session stays revoked after
  reactivation.
- The 8 h of activity (SC-004) and the 24 h cap use the test clock in `SessionLifetimeIT` and `UserRefreshFlowIT`.

**4. US4 (sign-out)**

- Logout gets 204.
- Replaying the old access token and the old refresh token both get 401.
- Another device stays signed in.
- The admin session of the same person stays signed in.

**5. US5 (isolation)**

- A user token on `/admin/me` gets 403, and an admin token on `/portal/me` gets 403.
- Cross-portal refresh tokens get 401 in both directions.
- No token gets 401.
- Route redirects (`/login?to=…`, `?denied=1`, signed-in user on `/login`) are covered by `guards.spec.ts`.

**6. Security**

- No BCrypt hash appears in any response body.
- With Redis stopped, sign-in gets 503 and no cookie, and works again once Redis is back.
- Audit rows carry `account_type`: user events are `USER` (including `LOGIN_INACTIVE`, `LOCKED`, `LOGOUT` and
  `REFRESH_FAILURE`), admin events are `ADMIN`.
- Late refresh reuse revoking the session is covered by `UserRefreshFlowIT`.

### Dev server

- `pnpm dev` serves on `http://localhost:5174`, and `/login` returns 200.
- With an empty `VITE_API_BASE_URL`, `POST /portal/login` through the `/portal` proxy returns 200 with the user
  profile.
- Vietnamese names (`Alice Nguyễn`) round-trip correctly.
- The first sign-in after startup took about 2.3 s at the API, while the JVM warmed up.

## Not yet done (manual, needs a person at a browser)

- [ ] **SC-001**: open `http://localhost:5174/login` and sign in. It should take under 10 s from opening the page
  to `/`.
- [ ] **FR-016**: check `/login` at mobile width (e.g. 375 px in DevTools device mode). The form should be fully
  usable and the illustration hidden.
