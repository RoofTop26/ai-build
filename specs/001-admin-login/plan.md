# Implementation Plan: Admin Portal Login

**Branch**: `001-admin-login` | **Date**: 2026-12-07 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/001-admin-login/spec.md`

## Summary

Username + password sign-in for admins with a short-lived access token, a rotating refresh token
for silent renewal, Redis-backed lockout and revocation, and admin-only route protection.
Backend is a new Spring Boot service (`services/user-management`) using standard Spring
Security; frontend is the existing Vuexy-based `apps/admin-portal` using the Vuexy login page,
Pinia for auth state and a router guard. Decisions are in [research.md](research.md).

## Technical Context

**Language/Version**: Java 25 (LTS), Spring Boot 4.x; TypeScript 5.9 (strict), Vue 3.5

**Primary Dependencies**: Spring Web MVC, Spring Security, Spring Data JPA, Spring Data Redis, Flyway, jjwt, Bean Validation; Vuetify 3.10, Pinia 3, vue-router, ofetch (already in admin-portal)

**Storage**: existing MySQL database `defaultdb` on Aiven (SSL required; legacy `admins` table reused, Flyway baseline-on-migrate) for admin accounts and audit events; Redis for failed-attempt counters, lock state and revoked sessions

**Testing**: JUnit 5, MockMvc / Spring Security Test, Testcontainers (MySQL, Redis); Vitest + Vue Test Utils (+ MSW or fetch mocks) for the portal

**Target Platform**: Linux server (Docker) + modern evergreen browsers

**Project Type**: web application (backend service + SPA)

**Performance Goals**: login p95 < 500 ms server-side (BCrypt dominated); token validation adds < 5 ms (one Redis lookup)

**Constraints**: first admin only via dev-profile bootstrap; no unauthenticated privileged endpoint; Redis outage fails closed for login/refresh; secrets only via environment variables; identical response shape and similar timing for all credential failures

**Scale/Scope**: tens of admins, < 50 concurrent sessions; 1 login page, dashboard guard, sign-out control

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | How |
|-----------|--------|-----|
| I. Test-First | PASS | Every task pairs a failing test first; Testcontainers integration tests; Vitest on store, guard, login page |
| II. Backend stack | PASS | Spring Boot 4.x / Java 25, Spring Security `SecurityFilterChain`, BCrypt, Flyway baseline-on-migrate (`ddl-auto=validate`), MySQL, Redis, jjwt, env-only secrets |
| III. Auth security baseline | PASS | DTO-only responses; no public privileged endpoint; refresh rotation + reuse detection; logout revoke; per-role limiter keyed `admin-login:<username>`, fail-closed; generic errors; SLF4J, no secret logging |
| IV. Frontend | PASS | Vuexy login page reused, Pinia store, typed API client, guard checks session + role, API base URL from env |
| V. Simplicity & scope | PASS | Only admin login; no registration, reset or MFA |

Post-design re-check: PASS (no new violations; see Complexity Tracking, empty).

## Project Structure

### Documentation (this feature)

```text
specs/001-admin-login/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   └── admin-auth.openapi.yaml
└── tasks.md             # created by /speckit-tasks
```

### Source Code (repository root)

```text
services/user-management/
├── pom.xml
├── src/main/java/com/example/usermanagement/
│   ├── UserManagementApplication.java
│   ├── config/            # SecurityConfig, properties (token TTLs, lockout), CORS
│   ├── auth/
│   │   ├── AdminAuthController.java      # /admin/login, /refresh, /logout, /me
│   │   ├── AuthService.java
│   │   ├── LoginAttemptService.java      # Redis counters + lock
│   │   ├── SessionRevocationService.java # Redis revoked sid / jti
│   │   ├── TokenService.java             # jjwt issue/parse
│   │   ├── JwtAuthenticationFilter.java  # bearer -> Authentication (Spring Security)
│   │   └── dto/
│   ├── admin/             # Admin entity, repository, UserDetailsService,
│   │                      # DevAdminBootstrap (@Profile("dev"))
│   ├── audit/             # AuditEvent entity + service
│   └── error/             # GlobalExceptionHandler -> {"error": "..."}
├── src/main/resources/
│   ├── application.yml
│   └── db/migration/
│       ├── V1__legacy_admins_baseline.sql   # legacy admins table (baseline)
│       └── V2__admin_auth.sql               # active column, unique username, auth_audit_events
└── src/test/java/com/example/usermanagement/
    ├── unit/              # TokenService, LoginAttemptService, AuthService
    ├── web/               # MockMvc + security rules
    └── integration/       # Testcontainers end-to-end flows

apps/admin-portal/
├── src/
│   ├── stores/auth.ts                 # Pinia: user, accessToken (memory), actions
│   ├── utils/api.ts                   # ofetch client: bearer + 401 -> single refresh retry
│   ├── plugins/1.router/guards.ts     # requiresAuth / admin role / redirect-back
│   ├── pages/login.vue                # Vuexy login page adapted
│   └── layouts/components/UserProfile.vue  # sign-out control
└── tests/                             # Vitest: store, guard, api client, login page
```

**Structure Decision**: Web application layout using the two constitution-mandated roots:
`services/user-management` (new) and `apps/admin-portal` (existing Vuexy copy). The
`user-portal` is untouched.

## Assumptions

- App cũ phải tắt khi dùng service mới (vì POST /admin/admins công khai). The legacy app is not in production and never runs in parallel with `services/user-management` on `defaultdb` (it would also run `ddl-auto=update` on the Flyway-managed schema).
- Admin portal and API are on the same site; the client sends credentials (`credentials: 'include'`) and the API allows credentials for `ADMIN_CORS_ORIGIN` only.
- `admins.username` collation is recorded in T007; matching and uniqueness are on `LOWER(TRIM(username))`.

## Out of Scope / Future Work

- **Creating the first admin in production**: not handled in this feature. `DevAdminBootstrap` runs only under the `dev` profile; production has no admin-creation path yet. A separate feature must define one (e.g. one-time script or migration) before go-live.
- Cross-tab synchronization (BroadcastChannel / Web Locks): dropped; tabs converge on their next server call (see research R8).
- Admin account management (create/edit/deactivate), password change and reset, MFA, "remember me".

## Complexity Tracking

No constitution violations to justify.
