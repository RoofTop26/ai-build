---

description: "Task list for Admin Portal Login"
---

# Tasks: Admin Portal Login

**Input**: Design documents from `/specs/001-admin-login/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/admin-auth.openapi.yaml, quickstart.md

**Tests**: REQUIRED (constitution I, TDD). In every phase, test tasks come first; run them and confirm they FAIL for the right reason before writing the implementation task that follows. Tests use Testcontainers only; the real Aiven database is never touched by tests.

**Organization**: Grouped by user story. BE = `services/user-management/src/main/java/com/example/usermanagement`, BT = `services/user-management/src/test/java/com/example/usermanagement`, FE = `apps/admin-portal`.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Parallelizable (different files, no dependency on unfinished tasks)
- **[Story]**: US1–US5 from spec.md

---

## Phase 1: Setup

- [X] T001 Create Spring Boot 4.x / Java 25 Maven project with Maven Wrapper in `services/user-management/pom.xml` (web, security, data-jpa, data-redis, validation, flyway-core + flyway-mysql, mysql-connector-j, jjwt 0.13, spring-boot-starter-test, spring-security-test, Testcontainers mysql/redis junit-jupiter)
- [X] T002 Create main class `BE/UserManagementApplication.java` and `application.yml` (env-based DB/Redis/`JWT_SECRET`/`ADMIN_CORS_ORIGIN`, `spring.jpa.hibernate.ddl-auto=validate`, MySQL `useSSL=true&requireSSL=true`, `spring.flyway.baseline-on-migrate=true`, `spring.flyway.baseline-version=1`, token TTL + lockout properties 15 min / 24 h / 5 attempts / 15 min lock / 10 s refresh grace) in `services/user-management/src/main/resources/application.yml`
- [X] T003 [P] Add `.env.example` (variable names only, no secrets: `DB_*`, `REDIS_*`, `JWT_SECRET`, `ADMIN_CORS_ORIGIN`, dev-only `ADMIN_USERNAME`, `ADMIN_PASSWORD`) in `services/user-management/.env.example` (`.env` is already git-ignored)
- [X] T004 [P] Add Vitest + @vue/test-utils + jsdom + MSW (or fetch mock), `test`/`typecheck` scripts and `vitest.config.ts` in `FE/package.json`, `FE/vitest.config.ts`
- [X] T005 [P] Confirm ESLint and `vue-tsc` pass on the untouched portal baseline (`FE/package.json` scripts)
- [X] T006 [P] Add CI workflow running `./mvnw verify`, `pnpm test`, `pnpm lint`, `pnpm typecheck`; red CI blocks merge (constitution workflow) in `.github/workflows/ci.yml`
- [X] T007 Read-only check against the real legacy database: run `SHOW CREATE TABLE admins` and the duplicate-username query from `quickstart.md`; record the exact column types, nullability and `username` collation in `specs/001-admin-login/research.md` (R10 open item) and update data-model.md `admins.username` / `admins.password` and the contract `username.maxLength` if they differ; stop if duplicates exist (manual, no writes)

---

## Phase 2: Foundational (blocks all user stories)

**⚠️ No user story work starts until this phase is complete**

### Tests first
- [X] T008 [P] Write failing tests in `BT/integration/MigrationIT.java`: (a) fresh Testcontainers MySQL → V1 + V2 apply and Hibernate `validate` passes; (b) DB pre-loaded with the legacy `admins` schema and existing rows → baseline-on-migrate skips V1, V2 adds `admins.active` (data-model.md `admins.active`, existing rows become active) and unique `admins.username` (data-model.md `admins.username`) without dropping/renaming columns; (c) duplicate usernames make V2 fail
- [X] T009 [P] Write failing unit tests for `TokenService` (issue/parse access and refresh, `typ` enforcement, expiry with injected `Clock`, tampered signature, refresh `exp` constant across rotation) in `BT/unit/TokenServiceTest.java`
- [X] T010 [P] Write failing tests for `DevAdminBootstrap`: creates one admin from `ADMIN_USERNAME`/`ADMIN_PASSWORD` under profile `dev` only when `admins` is empty; no second on restart; warns and creates nothing when vars missing/blank; bean absent under non-dev profiles; password never logged; stored value is a BCrypt hash in `BT/admin/DevAdminBootstrapTest.java`
- [X] T011 [P] Write failing test: errors serialize as `{"error": "..."}` and unexpected exceptions leak no internals in `BT/web/GlobalExceptionHandlerTest.java`
- [X] T012 [P] Write failing Vitest tests for the API client: attaches bearer token, sends credentials and the `X-Requested-With` header on refresh, concurrent 401s share one in-flight refresh, retry once, refresh failure clears session in `FE/tests/utils/api.spec.ts`

### Implementation
- [X] T013 [P] Configure `PasswordEncoder` (BCrypt), Redis template, and typed `@ConfigurationProperties` for TTLs/lockout/grace in `BE/config/AuthProperties.java`, `BE/config/BeansConfig.java`
- [X] T014 Create Flyway migrations in `services/user-management/src/main/resources/db/migration/`: `V1__legacy_admins_baseline.sql` (legacy `admins` schema as confirmed in T007: data-model.md `admins.id`, `admins.username`, `admins.password`) and `V2__admin_auth.sql` (data-model.md `admins.active` default TRUE, unique `admins.username`; create `auth_audit_events` with data-model.md `auth_audit_events.id`, `.event_type`, `.username`, `.admin_id`, `.session_id`, `.ip`, `.created_at` indexed). Do not drop/rename columns or create another admins table (T008 must pass)
- [X] T015 [P] Implement `Admin` entity mapped to the legacy table (data-model.md `admins.id`, `admins.username`, `admins.password`, `admins.active`) and `AdminRepository` lookup on `LOWER(TRIM(username))` in `BE/admin/Admin.java`, `BE/admin/AdminRepository.java`
- [X] T016 [P] Implement `AuditEvent` entity (data-model.md `auth_audit_events.*` fields as in T014) and `AuditService` (never records passwords/tokens) in `BE/audit/AuditEvent.java`, `BE/audit/AuditService.java`
- [X] T017 Implement `TokenService` with jjwt, claims per data-model.md "Token claims" (`role` constant ADMIN), injected `Clock`, `JWT_SECRET` ≥ 32 bytes validated at startup in `BE/auth/TokenService.java` (depends on T013; T009 must pass)
- [X] T018 [P] Implement `GlobalExceptionHandler` and error DTO in `BE/error/GlobalExceptionHandler.java` (T011 must pass)
- [X] T019 Implement `DevAdminBootstrap` (`@Profile("dev")`, `ApplicationRunner`, uses `PasswordEncoder` from T013) in `BE/admin/DevAdminBootstrap.java` (depends on T013, T015; T010 must pass)
- [X] T020 [P] Create typed Pinia auth store skeleton (`user {id, username, role}`, in-memory `accessToken`, `status`, `expiresAt`) in `FE/src/stores/auth.ts`
- [X] T021 Implement typed ofetch client with bearer header, `credentials: 'include'`, `X-Requested-With: admin-portal` on `/admin/refresh`, 401 → single shared refresh → one retry, base URL from env in `FE/src/utils/api.ts` (depends on T020; T012 must pass)

**Checkpoint**: migrations, tokens, bootstrap, error handling, client skeleton ready

---

## Phase 3: User Story 1 - Sign in with username and password (P1) 🎯 MVP

**Goal**: Admin signs in with username + password and reaches the dashboard; all credential failures show one generic Vietnamese message.

**Independent Test**: quickstart scenario 1.

### Tests first
- [X] T022 [P] [US1] Write failing MockMvc contract tests for `POST /admin/login` per `contracts/admin-auth.openapi.yaml`: 200 body + refresh cookie flags (HttpOnly, Secure, SameSite=Strict, Path=/admin); 400 on blank username/password and on a password over 72 bytes (UTF-8, e.g. multi-byte Vietnamese text) — never 500; response never contains the password hash in `BT/web/AdminLoginControllerTest.java`
- [X] T023 [P] [US1] Write failing unit tests for `AuthService.login`: success; unknown username, wrong password and `admins.active=false` all throw the identical `InvalidCredentials`; unknown username still performs a dummy BCrypt check; username matched on `LOWER(TRIM(username))`; a >72-byte password never reaches the encoder; audit events written in `BT/unit/AuthServiceLoginTest.java`
- [X] T024 [P] [US1] Write failing Testcontainers integration test: bootstrap admin → login → `GET /admin/me` returns profile in `BT/integration/LoginFlowIT.java`
- [X] T025 [P] [US1] Write failing Vitest tests for the login page: field validation (empty username, empty password), all labels/messages in Vietnamese (FR-017), generic error message displayed, submit disabled while the request is pending so a double-click sends one request (FR-002), success redirects to dashboard (`index.vue`) or `?to=` in `FE/tests/pages/login.spec.ts`
- [X] T026 [P] [US1] Write failing Vitest tests for auth store `login()` (sets user/token/status, error mapping 401/429/503) in `FE/tests/stores/auth.spec.ts`

### Implementation
- [X] T027 [US1] Implement `AuthService.login` (equalized timing, generic failure) and `AdminUserDetailsService` in `BE/auth/AuthService.java`, `BE/admin/AdminUserDetailsService.java` (T023 must pass)
- [X] T028 [US1] Implement `AdminAuthController` `POST /admin/login` and `GET /admin/me`, DTOs (`LoginRequest`, `AuthResponse`, `AdminProfile` — no entities exposed), refresh cookie writer in `BE/auth/AdminAuthController.java`, `BE/auth/dto/` (T022, T024 must pass; needs the filter from T034 for `/admin/me`, see Dependencies)
- [X] T029 [P] [US1] Adapt Vuexy login page from `reference/vuexy-full/src/pages/login.vue` into `FE/src/pages/login.vue` (username + password, Vietnamese texts, generic error alert, disabled-while-pending submit, Vuexy styling/illustration, responsive) (T025 must pass)
- [X] T030 [US1] Implement auth store `login()` calling `/admin/login` in `FE/src/stores/auth.ts` (T026 must pass)
- [X] T031 [US1] Make `FE/src/pages/index.vue` the dashboard landing page and set the default redirect after login in `FE/src/plugins/1.router/index.ts`

**Checkpoint**: Admin can sign in end-to-end (MVP)

---

## Phase 4: User Story 5 - Admin-only access to protected pages (P1)

**Goal**: Signed-out visitors and non-admins cannot reach admin pages or data.

**Independent Test**: quickstart scenario 5.

### Tests first
- [X] T032 [P] [US5] Write failing MockMvc security tests: no token → 401; malformed/expired token → 401; refresh token or wrong `typ` used as bearer → 401; valid non-ADMIN role → 403; ADMIN → 200; `/admin/login` and `/admin/refresh` public; no other public admin endpoint (including admin creation) in `BT/web/SecurityRulesTest.java`
- [X] T033 [P] [US5] Write failing Vitest tests for route guard: signed-out → `/login?to=<path>`; silent refresh attempted once before redirect; non-admin denied; admin on `/login` → dashboard; `/login` is public in `FE/tests/plugins/guards.spec.ts`

### Implementation
- [X] T034 [US5] Implement `JwtAuthenticationFilter` (bearer → `Authentication`, `typ=access` only) and stateless `SecurityConfig` (`/admin/login`, `/admin/refresh` permitAll; `/admin/**` requires `hasRole('ADMIN')`; JSON 401/403 handlers; CORS from `ADMIN_CORS_ORIGIN` with `allowCredentials(true)`, no wildcard origin) in `BE/auth/JwtAuthenticationFilter.java`, `BE/config/SecurityConfig.java` (T032 must pass)
- [X] T035 [US5] Implement global `beforeEach` guard with `meta.public`, `?to=` redirect, role check, silent-refresh-before-redirect in `FE/src/plugins/1.router/guards.ts` and register it in `FE/src/plugins/1.router/index.ts` (T033 must pass)
- [X] T036 [P] [US5] Add "access denied" handling (403 → notice/redirect) in `FE/src/utils/api.ts` and `FE/src/pages/[...error].vue`

**Checkpoint**: Only signed-in admins reach admin pages/data

---

## Phase 5: User Story 2 - Temporary lockout (P2)

**Goal**: 5 consecutive failures lock sign-in for 15 minutes, uniformly for known and unknown usernames.

**Independent Test**: quickstart scenario 2.

### Tests first
- [X] T037 [P] [US2] Write failing unit/Testcontainers-Redis tests for `LoginAttemptService`: atomic increment (concurrent requests cannot exceed the limit), lock at 5, lock TTL 15 min, reset on success and after TTL, keys `admin-login:fail:<username>` / `admin-login:lock:<username>` (normalized), unknown usernames counted, Redis error ⇒ fail closed in `BT/unit/LoginAttemptServiceTest.java`
- [X] T038 [P] [US2] Write failing MockMvc tests: locked → 429 + `Retry-After` even with correct password; identical behavior for unknown username; Redis down → 503 and no session in `BT/web/LoginLockoutTest.java`
- [X] T039 [P] [US2] Write failing Vitest tests: 429 shows Vietnamese lock message with retry time and disables submit until it elapses in `FE/tests/pages/login-lockout.spec.ts`

### Implementation
- [X] T040 [US2] Implement `LoginAttemptService` (Redis `INCR`+`EXPIRE` via Lua/script, lock key, `Retry-After` calculation) in `BE/auth/LoginAttemptService.java` (T037 must pass)
- [X] T041 [US2] Integrate lockout check/record into `AuthService.login`, add `AccountLockedException` → 429 and `ServiceUnavailable` → 503 mapping, write `LOCKED` audit event in `BE/auth/AuthService.java`, `BE/error/GlobalExceptionHandler.java` (T038 must pass)
- [X] T042 [P] [US2] Implement locked state UI in `FE/src/pages/login.vue` and `FE/src/stores/auth.ts` (T039 must pass)

**Checkpoint**: Brute force is throttled

---

## Phase 6: User Story 3 - Persistent session with automatic renewal (P2)

**Goal**: Rotating refresh keeps active admins signed in up to 24 h; reload restores the session; failed renewal returns to login with a notice. No cross-tab synchronization (research R8).

**Independent Test**: quickstart scenario 3.

### Tests first
- [X] T043 [P] [US3] Write failing unit tests for `SessionRevocationService` (`revoked:jti:<jti>`, `revoked:sid:<sid>` keys and TTLs, fail closed) in `BT/unit/SessionRevocationServiceTest.java`
- [X] T044 [P] [US3] Write failing MockMvc/IT tests for `POST /admin/refresh`: requires cookie and `X-Requested-With: admin-portal`; rotates cookie and revokes old `jti`; reuse of a rotated `jti` inside the 10 s grace window (data-model.md Redis `revoked:jti` holds the rotation timestamp) → 401 without revoking the session; reuse outside the window revokes the whole `sid`; expired/other-`typ`/revoked token → 401 and cookie cleared; 24 h absolute cap not extended by rotation; Redis down → 503 in `BT/integration/RefreshFlowIT.java`
- [X] T045 [P] [US3] Write failing test: an access token whose `sid` is revoked is rejected with 401 on any `/admin/**` request in `BT/web/RevokedSessionAccessTest.java` (must fail before T048)
- [X] T046 [P] [US3] Write failing Vitest tests: scheduled silent refresh ~60 s before expiry; reload restores session via refresh; failed refresh is retried once after ~500 ms then redirects to `/login` with session-ended notice; concurrent callers share one refresh promise in `FE/tests/stores/auth-refresh.spec.ts`
- [X] T047 [P] [US3] Write failing simulated-clock test for SC-004: 8 hours of activity with renewals every ≤ 15 min causes zero forced re-logins, while idle past the 24 h cap forces login in `BT/integration/SessionLifetimeIT.java`

### Implementation
- [X] T048 [US3] Implement `SessionRevocationService` in `BE/auth/SessionRevocationService.java` (T043 must pass) and extend `JwtAuthenticationFilter` to reject access tokens whose `sid` is revoked in `BE/auth/JwtAuthenticationFilter.java` (T045 must pass)
- [X] T049 [US3] Implement `AuthService.refresh` (rotation storing the rotation timestamp in `revoked:jti:<jti>`, 10 s grace, reuse detection, audit `REFRESH_FAILURE`/`REFRESH_REUSE`) and `POST /admin/refresh` in `BE/auth/AuthService.java`, `BE/auth/AdminAuthController.java` (T044, T047 must pass)
- [X] T050 [US3] Implement store `refresh()` (with credentials + `X-Requested-With` via the API client), `init()` restore-on-load, expiry timer, one delayed retry, session-ended notice in `FE/src/stores/auth.ts`, `FE/src/main.ts` (T046 must pass)

**Checkpoint**: Active admins stay signed in; stale sessions are bounced

---

## Phase 7: User Story 4 - Sign out and session invalidation (P2)

**Goal**: Sign-out revokes the session server-side; old tokens are dead; other devices unaffected.

**Independent Test**: quickstart scenario 4.

### Tests first
- [X] T051 [P] [US4] Write failing MockMvc/IT tests for `POST /admin/logout`: 204; same access token → 401 afterwards; same refresh cookie → 401; cookie cleared; another session (different `sid`) still valid; unauthenticated/revoked → 401; audit `LOGOUT` in `BT/integration/LogoutFlowIT.java`
- [X] T052 [P] [US4] Write failing Vitest tests: sign-out control calls logout, clears store, redirects to `/login`; local state is cleared even if the request fails (e.g. 401) in `FE/tests/components/UserProfile.spec.ts`

### Implementation
- [X] T053 [US4] Implement `AuthService.logout` and `POST /admin/logout` (revoke `sid`, clear cookie) in `BE/auth/AuthService.java`, `BE/auth/AdminAuthController.java` (T051 must pass)
- [X] T054 [US4] Add sign-out control to the Vuexy user menu and store `logout()` in `FE/src/layouts/components/UserProfile.vue`, `FE/src/stores/auth.ts` (T052 must pass)

**Checkpoint**: All five stories complete

---

## Phase 8: Polish & Cross-Cutting

- [X] T055 [P] Add log hygiene test + fix: no `System.out`, no tokens/passwords/hashes in logs (SLF4J) in `BT/web/LogHygieneTest.java`
- [X] T056 [P] Add response-time parity test for unknown username vs wrong password (within tolerance) in `BT/integration/TimingParityIT.java`
- [X] T057 [P] Add `services/user-management/README.md` and update `FE/README.md` with env vars and run/test instructions
- [ ] T058 Execute every scenario in `quickstart.md` (including the manual SC-001 stopwatch check) against a local stack and record results — API-level scenarios done 2026-12-07 (see validation.md); manual browser checks incl. SC-001 stopwatch still pending
- [X] T059 Review against constitution III checklist (no public privileged endpoint, DTO-only, typ claims, fail-closed, generic errors) and fix gaps

---

## Dependencies & Execution Order

- Phase 1 → Phase 2 → stories. T007 (read-only DB check) must precede T014 (V1). Within Phase 2: T013 before T017 and T019; T014 before T015/T019.
- US1 first (MVP). T028's `GET /admin/me` needs the filter from T034: implement T034 before finishing T028/T024 (or temporarily permit-all and tighten in T034).
- US2 (T040–T042) depends on US1 `AuthService`. US3 depends on US1 + US5 filter. US4 depends on US3's `SessionRevocationService` (T048).
- Within a story: tests → entities/services → controllers → UI.
- Order of delivery: US1 → US5 → US2 → US3 → US4 → Polish.

## Parallel Opportunities

- Phase 2 tests T008–T012 together; T013, T015, T016, T018, T020 together after T014 where noted.
- Per story: all test tasks marked [P] run together; backend and frontend tracks run in parallel (e.g., US1: T027/T028 ∥ T029/T030).
- US2 frontend (T039, T042) is independent of backend until integration.

## Implementation Strategy

- **MVP**: Phases 1–3 (US1), then immediately Phase 4 (US5) since an unprotected admin area is not shippable.
- Deliver US2, US3, US4 incrementally; each is independently testable per its quickstart scenario.
- Never merge a task whose test was not seen failing first.
