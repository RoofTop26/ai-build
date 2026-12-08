---

description: "Task list for User Portal Login"
---

# Tasks: User Portal Login

**Input**: Design documents from `/specs/002-user-login/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/user-auth.openapi.yaml, quickstart.md

**Tests**: REQUIRED (constitution I, TDD). In every phase the test tasks come first. Run them and confirm they FAIL for the right reason before writing the implementation task that follows. Tests use Testcontainers only and never touch the real Aiven database. The whole 001 test suite (backend and admin-portal) must stay green after every task.

**Organization**: Tasks are grouped by user story. Path abbreviations:
- BE = `services/user-management/src/main/java/com/example/usermanagement`
- BT = `services/user-management/src/test/java/com/example/usermanagement`
- MIG = `services/user-management/src/main/resources/db/migration`
- FE = `apps/user-portal`
- AP = `apps/admin-portal` (source of the ported files, read only)

**Agreed decisions (2026-12-08)**:
- The backend reuses 001 through `AccountRealm`.
- The frontend copies and adapts the admin-portal files. There is no shared package.
- `apps/user-portal` is committed unchanged first.
- Admins sign in once more after deploy, because refresh tokens now carry `role`.
- T001 (read-only DB check) is reported to the user before any migration is written.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on an unfinished task)
- **[Story]**: US1–US5 from spec.md

---

## Phase 1: Setup

- [X] T001 Run a read-only check against the real legacy database, using the credentials in `services/user-management/.env`. Use SELECT and SHOW only, never write.
  - Run `SHOW CREATE TABLE users`.
  - From `information_schema.COLUMNS`, read each column's type, nullability and the collation of `username`.
  - Run the duplicate query `SELECT LOWER(TRIM(username)), COUNT(*) FROM users GROUP BY LOWER(TRIM(username)) HAVING COUNT(*) > 1`.
  - Run `SELECT status, COUNT(*) FROM users GROUP BY status`.
  - Count rows with NULL `username` and NULL `password`.
  - Check whether a unique key on `username` exists.
  - Record the results in `specs/002-user-login/research.md` (U6 "Inspection result") and correct `data-model.md` `users.*` (`users.id`, `users.username`, `users.password`, `users.name`, `users.status`) and the contract `LoginRequest.username.maxLength` where they differ.
  - **STOP and report the findings to the user. Wait for approval before T013 (migrations).** If duplicates exist, also stop.
- [X] T002 Commit `apps/user-portal` exactly as it is now (raw Vuexy baseline) in its own commit, so later diffs show only the login work. First confirm that `node_modules`, `dist` and `.env` are git-ignored in `FE/.gitignore`.
- [X] T003 [P] Port the test setup from AP into FE:
  - Add Vitest, @vue/test-utils and jsdom (the same versions as `AP/package.json`), plus the `test`, `test:watch` and `lint:check` scripts, to `FE/package.json`. Update `FE/pnpm-lock.yaml` with `pnpm install`.
  - Copy `AP/vitest.config.ts` → `FE/vitest.config.ts`.
  - Copy `AP/tests/support/fetchMock.ts` and `AP/tests/support/mountPage.ts` → `FE/tests/support/`.
- [X] T004 [P] Set the dev server to port 5174 and proxy `/portal` to `process.env.VITE_DEV_API_TARGET || 'http://localhost:8080'` (same pattern as the `/admin` proxy in AP) in `FE/vite.config.ts`. Add `VITE_API_BASE_URL` to `FE/.env.example`.
- [X] T005 [P] Confirm that `pnpm lint:check`, `pnpm typecheck` and `pnpm test` (no tests yet) pass on the baseline (`FE/package.json`).
- [X] T006 [P] Add a `user-portal` job that mirrors the `admin-portal` job (install, lint:check, typecheck, test) to `.github/workflows/ci.yml`.

---

## Phase 2: Foundational (blocks all user stories)

**Goal**: The 001 auth code becomes realm-aware (`ADMIN` | `USER`) with no change in admin behavior. Migrations V3/V4, the `users` account adapter, and the ported FE client skeleton are in place.

**⚠️ No user story work starts until this phase is complete. T013 needs T001 approved by the user.**

### Tests first
- [X] T007 [P] Extend `BT/integration/MigrationIT.java` with failing cases:
  - (a) A fresh DB applies V1–V4, and Hibernate `validate` passes.
  - (b) A DB pre-loaded with the legacy `users` schema exactly as recorded in T001, with rows, plus an existing `auth_audit_events` that has admin rows: V3 is a no-op and `users` data is unchanged. V4 renames data-model.md `auth_audit_events.admin_id` to `auth_audit_events.account_id` and adds data-model.md `auth_audit_events.account_type`. Existing rows get `ADMIN`.
  - (c) Only if T001 found no unique key on `users.username`: duplicate usernames make V4 fail before any other change. **Not applicable**: T001 found the legacy unique key `UKr43af9ap4edm43mmtq01oddj6`.
- [X] T008 [P] Write failing cases in `BT/unit/TokenServiceTest.java`:
  - A token pair issued for realm `USER` has `role=USER` in both the access and refresh tokens, per data-model.md "Token claims".
  - `parseRefresh` returns the role.
  - A refresh token without `role` is rejected.
  - Existing ADMIN cases still pass.
- [X] T009 [P] Write failing cases in `BT/unit/LoginAttemptServiceTest.java`: realm `USER` uses keys `user-login:fail:<u>` and `user-login:lock:<u>` (data-model.md Redis). Failures for one realm never change the other realm's counter or lock.
- [X] T010 [P] Rewrite `BT/unit/AuthServiceLoginTest.java` against realm `ADMIN`, with a fake `AccountDirectory` in place of `AdminRepository`. The assertions stay the same, including "inactive admin = generic 401". The tests must fail to compile until T012 and T015–T018 exist.
- [X] T011 [P] Port `AP/tests/utils/api.spec.ts` to `FE/tests/utils/api.spec.ts` with `/portal/*` paths and `X-Requested-With: user-portal`. Add a failing case: a 403 from an auth endpoint (`/portal/login`) does NOT clear the session or call the forbidden handler, and a 403 from other endpoints still does.

### Implementation
- [X] T012 [P] Add `AccountRealm` (`ADMIN`, `USER`: role, lockout prefix, cookie name and path, `X-Requested-With` value, `revealInactive`, per research U1/U2/U4/U5), `AuthAccount` (id, username, passwordHash, active), the `AccountDirectory` port, and `AdminAccountDirectory` over the existing `AdminRepository`. Files: `BE/auth/AccountRealm.java`, `BE/auth/AuthAccount.java`, `BE/auth/AccountDirectory.java`, `BE/admin/AdminAccountDirectory.java`.
- [X] T013 Write the migrations in MIG (after the user approves T001):
  - `V3__legacy_users_baseline.sql`: `CREATE TABLE IF NOT EXISTS users` reproducing the T001 schema exactly: data-model.md `users.id`, `users.username`, `users.password`, `users.name`, `users.email`, `users.dob`, `users.status`, `users.created_at`, `users.updated_at`.
  - `V4__user_auth.sql`:
    - Unique key on data-model.md `users.username` first, only if T001 found none.
    - Then rename data-model.md `auth_audit_events.admin_id` → `auth_audit_events.account_id`.
    - Then add data-model.md `auth_audit_events.account_type`.
  - Use unquoted identifiers (ANSI_QUOTES). Do not touch any other `users` column. T007 must pass.
- [X] T014 [P] Add the `User` entity, which maps only data-model.md `users.id`, `users.username`, `users.password`, `users.name`, `users.status`, is never serialized, and has a `toString` without the hash. Add `UserRepository` with lookup on `LOWER(TRIM(username))`, and `UserAccountDirectory`, which is active only when `status = 'ACTIVE'` (research U3). Files: `BE/user/User.java`, `BE/user/UserRepository.java`, `BE/user/UserAccountDirectory.java`. Depends on T012, T013.
- [X] T015 Update `AuditEvent` and `AuditService`: data-model.md `auth_audit_events.account_id` and `auth_audit_events.account_type`, `record(realm, type, …)`, and the new value `LOGIN_INACTIVE` of data-model.md `auth_audit_events.event_type` (`AuditEventType.LOGIN_INACTIVE`). Update every 001 caller and test. Files: `BE/audit/AuditEvent.java`, `BE/audit/AuditService.java`, `BE/audit/AuditEventType.java`. Depends on T013.
- [X] T016 Make `TokenService` realm-aware (role from the realm, `role` claim on refresh, `RefreshClaims.role`) in `BE/auth/TokenService.java`. T008 must pass.
- [X] T017 [P] Make `LoginAttemptService` take a realm for the key prefix in `BE/auth/LoginAttemptService.java`. T009 must pass.
- [X] T018 Make the session plumbing realm-aware:
  - Rename `AdminPrincipal` → `AccountPrincipal(accountId, role, sessionId)` and update `JwtAuthenticationFilter`.
  - Make `RefreshCookieFactory` take a realm for the cookie name and path.
  - Extract `SessionResponses`, which turns a token pair into the cookie and the response body.
  - Make `AuthService` use `AccountDirectory` and the realm for login, refresh, logout and current account.
  - Switch `AdminAuthController` to realm `ADMIN` and `SessionResponses`.

  Files: `BE/auth/AccountPrincipal.java`, `BE/auth/JwtAuthenticationFilter.java`, `BE/auth/RefreshCookieFactory.java`, `BE/auth/SessionResponses.java`, `BE/auth/AuthService.java`, `BE/auth/AdminAuthController.java`. Depends on T012, T015–T017. T010 and the **entire 001 backend suite** must pass, with the admin contract unchanged.
- [X] T019 [P] Replace `auth.cors.allowed-origin` with `allowed-origins` (`ADMIN_CORS_ORIGIN`, `USER_CORS_ORIGIN` default `http://localhost:5174`) in `BE/config/AuthProperties.java`, `BE/config/SecurityConfig.java` (CORS source), `services/user-management/src/main/resources/application.yml` and `services/user-management/.env.example`. Update the affected 001 tests.
- [X] T020 [P] Port the store skeleton from `AP/src/stores/auth.ts` to `FE/src/stores/auth.ts`, using `UserProfile {id, username, name, role: 'USER'}` and `AuthResponse.user` (contract `AuthResponse`, data-model.md "Client state").
- [X] T021 Port `AP/src/utils/api.ts` to `FE/src/utils/api.ts` with `/portal/*` auth endpoints and `X-Requested-With: user-portal`. Skip the forbidden handler for auth endpoints. Depends on T020. T011 must pass.

**Checkpoint**: Migrations are applied, every 001 test passes on the realm-aware code, and the FE client skeleton is ready.

---

## Phase 3: User Story 1 - Sign in with username and password (P1) 🎯 MVP

**Goal**: An active user signs in at the user portal `/login` and lands on `/`. Unknown username and wrong password show the same generic error. An inactive user with the correct password sees "Tài khoản chưa được kích hoạt".

**Independent Test**: quickstart scenario 1.

### Tests first
- [X] T022 [P] [US1] Write failing realm-`USER` cases in `BT/unit/AuthServiceLoginTest.java`:
  - Active user → session with role USER.
  - Unknown username, wrong password, or NULL data-model.md `users.password` → `InvalidCredentialsException` with exactly one BCrypt comparison each.
  - Inactive user with the wrong password → generic error and the failure is counted.
  - Inactive user with the correct password → `AccountInactiveException`, no token, counter reset, audit `LOGIN_INACTIVE` with `account_type=USER`.
  - Any data-model.md `users.status` other than `ACTIVE` counts as inactive.
  - Password over 72 bytes → generic failure.
- [X] T023 [P] [US1] Write failing MockMvc tests in `BT/web/UserLoginControllerTest.java` for `POST /portal/login`:
  - 200 with the contract `AuthResponse` shape and no password hash anywhere.
  - `Set-Cookie: user_refresh` with `HttpOnly; Secure; SameSite=Strict; Path=/portal`.
  - 401 with an identical body for unknown username and wrong password.
  - 403 `{"error":"Tài khoản chưa được kích hoạt"}` with no `Set-Cookie`.
  - 400 for an empty field or a password over 72 bytes.
  - 503 when Redis is down.
- [X] T024 [P] [US1] Write a failing Testcontainers flow in `BT/integration/UserLoginFlowIT.java`: seed users (active, inactive, NULL password) through the legacy schema, log in through `/portal/login`, then `GET /portal/me` returns the contract `UserProfile`. Audit rows have `account_type=USER`. A username differing only in letter case and surrounding spaces (e.g. `" Alice "` for `alice`) signs in to the same account (spec edge case; real MySQL collation).
- [X] T025 [P] [US1] Port and adapt the failing Vitest specs:
  - `FE/tests/stores/auth.spec.ts`: login posts to `/portal/login` and stores the session. Error kinds are `invalid` (401), `inactive` (403, message "Tài khoản chưa được kích hoạt"), `bad-request`, `unavailable`.
  - `FE/tests/pages/login.spec.ts`:
    - The Vuexy page renders the username and password fields, with no remember-me, social buttons, sign-up link or forgot-password link.
    - Empty-field validation blocks the submit.
    - Submit is disabled while pending.
    - Each message is shown.
    - Success redirects to a safe `?to=` target or to `/`.

### Implementation
- [X] T026 [US1] Add `AccountInactiveException` (Vietnamese message) and map it to 403 `{"error": …}` in `BE/auth/AccountInactiveException.java` and `BE/error/GlobalExceptionHandler.java`.
- [X] T027 [US1] Implement the realm `USER` login path in `BE/auth/AuthService.java`: lock check first; one BCrypt comparison; then, when the password matches and the account is inactive and `realm.revealInactive()`, reset the counter, audit, and throw `AccountInactiveException` (research U3). T022 must pass.
- [X] T028 [US1] Add `UserProfile` (`of(User)`, role `USER`, no hash) and `UserAuthResponse` in `BE/auth/dto/`. Add `UserAuthController` with `POST /portal/login` and `GET /portal/me` (active user only, otherwise 401) in `BE/auth/UserAuthController.java`. Permit `POST /portal/login` in `BE/config/SecurityConfig.java`. `/portal/me` needs the T033 rule: implement T033 before finishing T024, as in 001. T023 must pass.
- [X] T029 [US1] Implement store `login()` and `LOGIN_MESSAGES.inactive`, with 403 → `inactive`, in `FE/src/stores/auth.ts`. T025 store specs must pass.
- [X] T030 [US1] Build `FE/src/pages/login.vue` from the Vuexy auth-v2 login, adapted from `AP/src/pages/login.vue`:
  - Username and password fields, show/hide password, Vietnamese labels.
  - Remember-me, social login, sign-up and forgot-password links removed.
  - `meta: { public: true, layout: 'blank' }`.
  - Shows the error message from the store.

  T025 page specs must pass.

**Checkpoint**: The user can sign in. Inactive and generic errors behave as clarified.

---

## Phase 4: User Story 5 - User-only access to protected pages (P1)

**Goal**: Protected portal pages and data need a user session. Admin and user sessions never cross portals.

**Independent Test**: quickstart scenario 5.

### Tests first
- [X] T031 [P] [US5] Write failing cases in `BT/web/SecurityRulesTest.java` (and `BT/web/RevokedSessionAccessTest.java` for revoked user sessions):
  - `/portal/login` and `/portal/refresh` are public.
  - Other `/portal/**` paths: no token → 401, admin token → 403, user token → 200.
  - User token on `/admin/me` → 403.
  - Unknown paths are denied.
  - A revoked user `sid` → 401.
- [X] T032 [P] [US5] Port `AP/tests/plugins/guards.spec.ts` to `FE/tests/plugins/guards.spec.ts` using `isUser`. Cover:
  - Signed out → `/login?to=<path>`.
  - Non-USER profile → session cleared and `/login?denied=1`.
  - A signed-in user opening `/login` → safe `to` or `/`.
  - `safeRedirect` rejects `//host` and backslashes.

### Implementation
- [X] T033 [US5] Add `/portal/**` → `hasRole('USER')` next to the admin rule, keep `anyRequest().denyAll()`, in `BE/config/SecurityConfig.java` (the filter already sets `ROLE_<role>` since T018). T031 must pass.
- [X] T034 [US5] Implement the guard:
  - Add `isUser` to `FE/src/stores/auth.ts`.
  - Port `AP/src/plugins/1.router/guards.ts` to `FE/src/plugins/1.router/guards.ts`.
  - Register it in `FE/src/plugins/1.router/index.ts`.
  - Mark the login and error pages `public`.

  T032 must pass.

**Checkpoint**: MVP shippable (US1 + US5).

---

## Phase 5: User Story 2 - Temporary lockout after repeated failures (P2)

**Goal**: After 5 failures, user portal sign-in is locked for 15 minutes, independently of the admin portal.

**Independent Test**: quickstart scenario 2.

### Tests first
- [ ] T035 [P] [US2] Write failing MockMvc cases for `/portal/login` in `BT/web/LoginLockoutTest.java`:
  - After 5 failures → 429 with `Retry-After`, even with the correct password.
  - Unknown usernames behave identically.
  - Success resets the counter.
  - An inactive user with the correct password resets the counter.
  - The lock check runs before the inactive check, so a locked inactive user gets 429.
  - Redis down → 503.
- [ ] T036 [P] [US2] Write a failing Testcontainers test in `BT/integration/UserLockoutIT.java`: the same username exists in `admins` and `users`. Locking `/portal/login` leaves `/admin/login` working, and the reverse also holds. Audit `LOCKED` carries the correct `account_type`.
- [ ] T037 [P] [US2] Port `AP/tests/pages/login-lockout.spec.ts` to `FE/tests/pages/login-lockout.spec.ts`: a 429 shows the Vietnamese lock message with the minutes taken from `Retry-After`, and the form stays usable afterwards.

### Implementation
- [ ] T038 [US2] Make sure the realm `USER` path in `BE/auth/AuthService.java` uses `LoginAttemptService` with realm `USER` for acquire, failure and success, and audits `LOCKED` with realm `USER`. T035 and T036 must pass.
- [ ] T039 [US2] Show the lock message from `LoginError.retryAfterSeconds` in `FE/src/pages/login.vue` and `FE/src/stores/auth.ts`. T037 must pass.

**Checkpoint**: Lockout works per portal.

---

## Phase 6: User Story 3 - Persistent session with automatic renewal (P2)

**Goal**: The session is renewed silently, survives a reload, is capped at 24 h, and ends if the user is no longer active.

**Independent Test**: quickstart scenario 3.

### Tests first
- [ ] T040 [P] [US3] Write a failing Testcontainers test in `BT/integration/UserRefreshFlowIT.java` for `/portal/refresh`:
  - Rotates the token and cookie, and requires `X-Requested-With: user-portal`.
  - Reuse within 10 s → 401 with the session kept. Later reuse → session revoked.
  - User set to `INACTIVE` → 401, session revoked and cookie cleared.
  - Every refused renewal is audited as `REFRESH_FAILURE` (or `REFRESH_REUSE` for late reuse) with `account_type=USER` (FR-017).
  - An admin refresh token sent to `/portal/refresh` → 401, and a user refresh token sent to `/admin/refresh` → 401 (research U2).
  - The 24 h absolute cap holds (test clock).
- [ ] T041 [P] [US3] Add a realm `USER` case in `BT/integration/SessionLifetimeIT.java`: 8 h of simulated activity with renewals causes zero forced re-logins (SC-004), and after 24 h re-login is required.
- [ ] T042 [P] [US3] Port `AP/tests/stores/auth-refresh.spec.ts` to `FE/tests/stores/auth-refresh.spec.ts`:
  - `init()` restores the session from the cookie.
  - The renewal timer fires 60 s before expiry.
  - Concurrent refreshes share one request.
  - A failed refresh is retried once after 500 ms.
  - When the session ends, the handler sends the user to `/login?expired=1&to=…`.

### Implementation
- [ ] T043 [US3] Add `POST /portal/refresh` (header check, realm `USER`) to `BE/auth/UserAuthController.java` and permit it in `BE/config/SecurityConfig.java`. In `BE/auth/AuthService.java`, refresh rejects a token whose `role` differs from the realm, and revokes the session when the account is not active. T040 and T041 must pass.
- [ ] T044 [US3] Wire the session-ended notice ("phiên đăng nhập đã kết thúc") on `?expired=1` in `FE/src/pages/login.vue`, and the renewal in `FE/src/stores/auth.ts`. T042 must pass.

**Checkpoint**: Sessions persist and renew.

---

## Phase 7: User Story 4 - Sign out and session invalidation (P2)

**Goal**: Sign-out revokes the current session server-side. Other devices and the admin portal session are unaffected.

**Independent Test**: quickstart scenario 4.

### Tests first
- [ ] T045 [P] [US4] Write a failing Testcontainers test in `BT/integration/UserLogoutFlowIT.java` for `POST /portal/logout`:
  - Returns 204 and the cookie is cleared.
  - Replaying the old access and refresh tokens → 401.
  - Another user session (different `sid`) still works.
  - An admin session for the same person still works.
  - Audit `LOGOUT` with `account_type=USER`.
  - An admin token → 403.
- [ ] T046 [P] [US4] Port `AP/tests/components/UserProfile.spec.ts` to `FE/tests/components/UserProfile.spec.ts`:
  - The menu shows the user's name or username.
  - Sign-out calls logout, clears the store and redirects to `/login`.
  - Local state is cleared even when the request fails.

### Implementation
- [ ] T047 [US4] Add `POST /portal/logout` (realm `USER`, clears `user_refresh`) to `BE/auth/UserAuthController.java`. T045 must pass.
- [ ] T048 [US4] Add the sign-out control to the Vuexy user menu (remove demo menu items that do not exist) and the store `logout()` in `FE/src/layouts/components/UserProfile.vue` and `FE/src/stores/auth.ts`. T046 must pass.

**Checkpoint**: All five stories are complete.

---

## Phase 8: Polish & Cross-Cutting

- [ ] T049 [P] Extend `BT/web/LogHygieneTest.java` and `BT/integration/TimingParityIT.java` to `/portal/login`:
  - No password, token or hash appears in the logs.
  - Unknown username, wrong password, and inactive with wrong password have comparable response times (SC-002): the difference between their median response times is under 50 ms.
- [ ] T050 [P] Document the `/portal` endpoints, `USER_CORS_ORIGIN` and the one-time admin re-login after deploy in `services/user-management/README.md`. Document port 5174, the proxy, and how to run and test in `FE/README.md`.
- [ ] T051 Review the change against the constitution III checklist and fix any gaps:
  - DTO-only responses.
  - Role on both token types.
  - Per-role limiter that fails closed.
  - Generic 401, and 403 only after the password is verified.
  - No public privileged endpoint.
- [ ] T052 Execute every scenario in `quickstart.md` against a local stack, including the manual SC-001 check and a responsive check of `/login` at mobile width (FR-016), and record the results in `specs/002-user-login/validation.md`.

---

## Dependencies & Execution Order

- **Phase 1 → Phase 2 → stories.**
  - T001 must be reported to the user and approved before T007/T013. T013 needs T001.
  - T002 comes before any FE change (T003+).
- **Within Phase 2:**
  - T012 comes before T014 and T018.
  - T013 comes before T014 and T015.
  - T015, T016 and T017 come before T018.
  - T020 comes before T021.
  - The full 001 suite must be green at the end of T018/T019.
- **Stories:**
  - US1 first (MVP). T028's `/portal/me` needs T033, so implement T033 before finishing T024/T028.
  - US2 depends on the US1 `AuthService` path.
  - US3 depends on US1 and the US5 rules.
  - US4 depends on US3 (refresh cookie handling).
- **Within a story:** tests → backend services → controllers → UI.
- **Delivery order:** US1 → US5 → US2 → US3 → US4 → Polish.

## Parallel Opportunities

- Phase 1: T003–T006 run together after T002.
- Phase 2:
  - Tests T007–T011 run together.
  - T012, T017, T019 and T020 run in parallel. T014 runs once T012 and T013 are done.
- Per story:
  - All [P] test tasks run together.
  - The backend track (BE/BT) and the frontend track (FE) run in parallel, for example US1: T026–T028 ∥ T029–T030.

## Implementation Strategy

- **MVP**: Phases 1–3 (US1), followed immediately by Phase 4 (US5), because a portal without access control cannot ship.
- Then deliver US2, US3 and US4 one at a time. Each is independently testable with its quickstart scenario.
- Commit per phase, as in 001. Never merge a task whose test was not seen failing first.
