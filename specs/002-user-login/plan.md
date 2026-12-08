# Implementation Plan: User Portal Login

**Branch**: `002-user-login` | **Date**: 2026-12-08 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/002-user-login/spec.md`

## Summary

Users of the user portal sign in with their username and password, against the existing legacy `users` table. The behavior is the same as the admin login (001): a generic error, a 5-attempt/15-minute lockout, a short-lived access token with a rotating refresh token, sign-out that revokes the session, and route protection by role. The one difference is that an inactive user who enters the correct password gets a 403 "Tài khoản chưa được kích hoạt".

On the backend, the 001 auth code is generalized with an `AccountRealm` (`ADMIN` | `USER`) rather than copied. A new `/portal` controller and a `users` account adapter are added. The frontend ports the 001 admin-portal auth files (store, API client, guard, Vuexy login page, sign-out) into `apps/user-portal`. Decisions are in [research.md](research.md). 001 decisions apply unless research overrides them.

## Technical Context

**Language/Version**: Java 25 (LTS), Spring Boot 4.x; TypeScript 5.9 (strict), Vue 3.5

**Primary Dependencies**: same as 001: Spring Web MVC, Spring Security, Spring Data JPA, Spring Data Redis, Flyway, jjwt, Bean Validation; Vuetify 3.10, Pinia 3, vue-router, ofetch; Vitest + Vue Test Utils (added to user-portal as in admin-portal)

**Storage**:
- MySQL `defaultdb`, SSL. The legacy `users` table is reused unchanged. `auth_audit_events` gains `account_type` and has `admin_id` renamed to `account_id`.
- Redis: `user-login:*` counters and locks, plus the shared `revoked:*` keys.

**Testing**: JUnit 5, MockMvc / Spring Security Test, Testcontainers (MySQL, Redis); Vitest + Vue Test Utils with fetch mocks. All 001 tests must stay green.

**Target Platform**: Linux server (Docker) + modern evergreen browsers

**Project Type**: web application (backend service + SPA)

**Performance Goals**: same as 001. Login p95 is under 500 ms server-side, and token validation adds under 5 ms.

**Constraints**:
- Every credential failure returns an identical response with similar timing (one BCrypt comparison on every path).
- Inactive status is revealed only after a correct password.
- Fail closed when Redis is down.
- The two portals' sessions and lockouts never cross.
- No legacy column is changed.
- Secrets come from env only.

**Scale/Scope**: up to thousands of user accounts and hundreds of concurrent sessions. Screens: 1 login page, the guard and a sign-out control in user-portal.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | How |
|-----------|--------|-----|
| I. Test-First | PASS | Each task starts with a failing test. New realm-specific tests cover user login, inactive, cross-portal denial and separate lockout. The 001 suite is the regression guard for the refactor. user-portal gets Vitest specs ported from admin-portal. |
| II. Backend stack | PASS | `/portal/refresh` is public but authenticated by the HttpOnly refresh cookie plus `X-Requested-With`, as allowed by constitution 1.0.2. Same service. Standard `SecurityFilterChain` with `/portal/**` → `hasRole('USER')`. BCrypt. Flyway: V3 is `IF NOT EXISTS` baseline, V4 is additive plus a rename on our own audit table. `ddl-auto=validate`. Env-only secrets (`USER_CORS_ORIGIN`). |
| III. Auth security baseline | PASS | DTO-only `UserProfile` (no hash). Short-lived access token with rotating refresh and revoke on logout. Limiter keyed per role (`user-login:*`) and fail closed. Generic 401. The inactive 403 is shown only after the password is verified (clarified in spec). Refresh tokens carry a role so they cannot cross portals. SLF4J, no secrets logged. |
| IV. Frontend | PASS | Vuexy auth-v2 login from `reference/vuexy-full`, Pinia store, one typed API client, guard checks session and USER role, base URL from env. No runtime code is shared with admin-portal: files are ported, not imported (research U8). |
| V. Simplicity & scope | PASS | Login, renewal and logout only. Registration, verification, reset and profile are out of scope. The realm abstraction replaces duplicated code rather than adding layers. No shared frontend package yet (YAGNI, research U8). |

Post-design re-check: PASS. Complexity Tracking is empty.

## Project Structure

### Documentation (this feature)

```text
specs/002-user-login/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   └── user-auth.openapi.yaml
└── tasks.md             # created by /speckit-tasks
```

### Source Code (repository root)

```text
services/user-management/
├── src/main/java/com/example/usermanagement/
│   ├── auth/
│   │   ├── AccountRealm.java             # NEW: ADMIN | USER (role, lockout prefix, cookie, header, revealInactive)
│   │   ├── AccountDirectory.java         # NEW: port: findByNormalizedUsername / findById -> AuthAccount
│   │   ├── AuthAccount.java              # NEW: id, username, passwordHash, active
│   │   ├── AccountPrincipal.java         # RENAMED from AdminPrincipal (+ role)
│   │   ├── AccountInactiveException.java # NEW -> 403 "Tài khoản chưa được kích hoạt"
│   │   ├── AuthService.java              # CHANGED: realm-aware login/refresh/logout
│   │   ├── TokenService.java             # CHANGED: role from realm; role claim on refresh
│   │   ├── LoginAttemptService.java      # CHANGED: key prefix from realm
│   │   ├── RefreshCookieFactory.java     # CHANGED: cookie name/path from realm
│   │   ├── JwtAuthenticationFilter.java  # CHANGED: AccountPrincipal
│   │   ├── SessionResponses.java         # NEW: shared token pair -> cookie + body helper
│   │   ├── AdminAuthController.java      # CHANGED: uses realm ADMIN + helper; contract unchanged
│   │   ├── UserAuthController.java       # NEW: /portal/login, /refresh, /logout, /me
│   │   └── dto/UserProfile.java, UserAuthResponse.java  # NEW
│   ├── admin/AdminAccountDirectory.java  # NEW adapter over AdminRepository
│   ├── user/                             # NEW: User entity (read-only use), UserRepository, UserAccountDirectory
│   ├── audit/                            # CHANGED: account_id, account_type, LOGIN_INACTIVE
│   ├── config/SecurityConfig.java        # CHANGED: /portal rules, CORS origins list
│   ├── config/AuthProperties.java        # CHANGED: cors.allowedOrigins
│   └── error/GlobalExceptionHandler.java # CHANGED: AccountInactiveException -> 403
├── src/main/resources/
│   ├── application.yml                   # CHANGED: USER_CORS_ORIGIN
│   └── db/migration/
│       ├── V3__legacy_users_baseline.sql # NEW: CREATE TABLE IF NOT EXISTS users (exact legacy schema)
│       └── V4__user_auth.sql             # NEW: audit account_id/account_type (+ users username unique if missing)
└── src/test/java/com/example/usermanagement/
    ├── unit/                             # + user realm cases (AuthService, LoginAttempt, Token)
    ├── web/                              # + UserLoginControllerTest, cross-portal SecurityRulesTest
    └── integration/                      # + UserLoginFlowIT, UserRefreshFlowIT, UserLogoutFlowIT, MigrationIT (V3/V4)

apps/user-portal/
├── vite.config.ts                        # port 5174, proxy /portal
├── vitest.config.ts, tests/support/*     # ported from admin-portal
├── .env.example                          # VITE_API_BASE_URL
├── src/
│   ├── stores/auth.ts                    # ported: /portal paths, UserProfile, 'inactive' error
│   ├── utils/api.ts                      # ported: X-Requested-With user-portal; no forbidden handler on auth endpoints
│   ├── plugins/1.router/guards.ts        # ported: isUser
│   ├── plugins/1.router/index.ts         # register guard
│   ├── pages/login.vue                   # Vuexy auth-v2 login, username field, extras hidden
│   └── layouts/components/UserProfile.vue  # sign-out control
└── tests/                                # store, api client, guard, login page, lockout, inactive, UserProfile
```

**Structure Decision**: Same two roots as 001, `services/user-management` and `apps/user-portal`.
- The backend is extended in place. Every admin path keeps its contract and the admin tests guard it.
- `apps/user-portal` is currently untracked. It is committed unchanged first as the Vuexy baseline, then the login work goes on top.
- `apps/admin-portal` changes only if it needs the same fix to skip the forbidden handler on auth endpoints. Admin login never returns 403, so no admin change is planned.

## Assumptions

- The legacy app stays stopped while the new service runs against `defaultdb` (as in 001).
- The legacy `users` schema is confirmed read-only before V3 is written. Any column that differs from [data-model.md](data-model.md) updates V3 and the entity, not the real table.
- Admins must sign in again once after deploy, because 001 refresh tokens have no `role` claim (research U2). 001 is not in production.
- The user portal and the API are same-site. In dev, `localhost:5174` and `localhost:8080` are same-site, and the Vite proxy keeps the cookie same-origin.

## Out of Scope / Future Work

- Registration, email verification and resending it, forgot/reset password, profile and change password (separate features).
- A shared frontend auth package (`packages/auth-client`). Revisit when another feature touches auth in both portals.
- Cross-tab sync and MFA, as in 001.

## Complexity Tracking

No constitution violations to justify.
