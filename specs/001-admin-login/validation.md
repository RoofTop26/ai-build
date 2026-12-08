# Validation: Admin Portal Login

**Date**: 2026-12-07. Records T058 (quickstart scenarios) and T059 (constitution III review).

## T058: quickstart scenarios against a local stack

**Setup**
- MySQL 8.4 and Redis 7 ran in throwaway Docker containers, removed afterwards.
- The service ran with profile `dev` and `ENV_FILE` pointed at a missing file, so `.env` was not read and the real
  Aiven database was not touched.
- The lock period was shortened to 20 s for this run only (`AUTH_LOCKOUT_LOCKDURATION=20s`).
- Checks were made at the API level with curl. 29 of 29 checks passed.

| Scenario | Result |
|---|---|
| 1. US1 sign in | Pass. Valid login returns 200. The cookie has HttpOnly, SameSite=Strict and Path=/admin. No hash in the body. `/admin/me` returns 200. Wrong password and unknown user give byte-identical bodies |
| 2. US2 lockout | Pass. After 5 failures the 6th attempt returns 429 with `Retry-After`. The same applies to an unknown username. A correct password while locked also gets 429. After the lock period the login succeeds and the counter resets |
| 3. US3 renewal | Pass. Refresh without the `X-Requested-With` header returns 401. Rotation returns 200 and the new token works. Reuse of the old refresh token within 10 s returns 401 and the session survives. Reuse after 10 s revokes the session |
| 3. SC-004, 24 h cap | Pass, covered by `SessionLifetimeIT` with a simulated clock (8 h of activity, 0 forced logins; cap enforced) |
| 4. US4 sign out | Pass. Logout returns 204 and the cookie is cleared (Max-Age=0). The old access and refresh tokens get 401. The other device's session keeps working |
| 5. US5 admin-only, API | Pass. No token, a garbage token, or a refresh token used as bearer all get 401. Unknown paths get 401. `POST /admin/admins` is not public |
| 6. Bootstrap | Pass. The first start created `qsadmin`. A restart logged "skipped: admins table is not empty" and the table still held 1 row |
| 7. Redis down | Pass after a fix (see below). Login and `/admin/me` return 503 in about 2 s and no cookie is set |

**Fix found during this run**

With Redis stopped, requests did fail closed, but only after about 60 s (the Lettuce default command timeout).
Setting `spring.data.redis.timeout` and `connect-timeout` to 2 s in `application.yml` fixed it. Re-checked:
503 in 2.05 s.

**Not executed: manual, in a browser**
- SC-001 stopwatch check, from opening `/login` to seeing the dashboard in under 10 s.
- The browser side of US3/US5:
  - a page reload keeps the session
  - the redirect to `/login?to=...`
  - the "session ended" notice

  These are covered by the Vitest tests (`guards.spec.ts`, `auth-refresh.spec.ts`, `login.spec.ts`) but have
  not been clicked through in a real browser.

## T059: constitution III checklist

| Rule | Status | Enforced by |
|---|---|---|
| No public privileged endpoint | OK | `SecurityRulesTest` (only `/admin/login` and `/admin/refresh` are public); quickstart check on `POST /admin/admins` |
| DTOs only, no password hash | OK | `AdminLoginControllerTest`, `AdminProfile`/`AuthResponse` DTOs |
| Token type enforced (`typ`) | OK | `TokenServiceTest`, `SecurityRulesTest` (refresh token as bearer → 401), `RefreshFlowIT` (access token as refresh → 401). Verify/reset tokens are out of scope for this feature |
| Short-lived access token, refresh, logout/revoke | OK | `RefreshFlowIT`, `RevokedSessionAccessTest`, `LogoutFlowIT`, `SessionLifetimeIT` |
| Login rate limit keyed per role, fail closed | OK | Keys use the `admin-login:` prefix. `LoginAttemptServiceTest`, `LoginLockoutTest`, `RefreshFlowIT` (503). Register and forgot-password are out of scope |
| One error shape, no internals | OK | `GlobalExceptionHandlerTest`. Security 401/403 and the filter's 503 use the same `{"error": ...}` body |
| No `System.out`, no secrets in logs | OK | `LogHygieneTest`, which was checked to fail when a password log is injected |
| Anti-enumeration timing | OK | `TimingParityIT`, which was checked to fail without the dummy BCrypt check |

## T058: browser check (2026-12-08)

Headless Chromium (Playwright) drove both portals:

- admin-portal on `localhost:5173`, user-portal on `localhost:5174`.
- The service ran from the built jar against a throwaway MySQL 8.4 container and a local Redis. `.env` and the real
  database were not used.
- Test accounts: admin `shared`, and users `alice` (ACTIVE) and `pending` (INACTIVE).

Result: **20 / 20 checks pass**, after one fix (see below).

### Sign-in time (SC-001)

Measured from opening `/login` to landing in the app. The browser filled the form instantly, so a person typing
adds only their typing time.

| Portal | Page ready | Signed in | Limit |
|---|---|---|---|
| admin-portal (5173) | 0.53 s | 0.82 s | 10 s |
| user-portal (5174) | 0.30 s | 0.50 s | 10 s |

### Desktop, 1366 px

- Sign-in works on both portals.
- After a reload (F5), the session is restored from the cookie.
- A signed-out visit to `/` goes to `/login?to=/`.
- A wrong password shows "Tên đăng nhập hoặc mật khẩu không đúng".
- An inactive user sees "Tài khoản chưa được kích hoạt".
- The user menu shows "Alice Nguyễn", "alice" and "Đăng xuất".
- Signing out of the user portal returns to `/login`, and the admin session in the same browser stays signed in.
- Admin sign-out returns to `/login`.

### Mobile, 375 px with touch (FR-016)

Both portals:

- No horizontal scrolling.
- The submit button is fully on screen.
- The illustration is hidden.
- Sign-in by tap works.

### Bug found and fixed

**Problem:** typing `/login` into the address bar while signed in showed the login form, in both portals. After a
page load the in-memory session is empty, and the guard did not try the refresh cookie on public pages.

**Fix:**

- In `guards.ts`, on the first navigation after a page load, `/login` now tries the cookie once and moves a
  signed-in visitor on.
- In-app navigation to `/login`, for example right after sign-out, never tries the cookie, so a sign-out that failed
  on the network cannot bounce the user back into the app.

**Tests added:** three in each portal's `guards.spec.ts`.
