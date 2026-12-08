# New System (Auth & User Management) Constitution

## Core Principles

### I. Test-First (NON-NEGOTIABLE)
TDD is mandatory in every layer. For each behavior: write a failing test, confirm it fails
for the right reason, write the minimum code to pass, then refactor. Production code MUST NOT
be merged without a test that failed first. Backend: JUnit 5 unit tests for services/JWT/rate
limit, `@WebMvcTest`/MockMvc for controllers and security rules, Testcontainers (MySQL, Redis)
for integration. Frontend: Vitest + Vue Test Utils for stores/composables/components, mocked
API for views. Mailgun is always faked/mocked in tests.
Rationale: the legacy system had a single `contextLoads()` test and shipped several auth flaws.

### II. Backend: services/user-management
Spring Boot REST service in `services/user-management`, layered Controller → Service →
Repository (Spring Data JPA), Maven Wrapper, **Java 25 (LTS)** and **Spring Boot 4.x**. Keeps legacy infrastructure: MySQL (SSL required), Redis (rate limit),
Mailgun REST (`HttpClient`, with timeouts), jjwt. Authentication and authorization MUST use
standard Spring Security (`SecurityFilterChain`, method security, BCrypt) — not a hand-written
filter. Roles: `ADMIN` and `USER`; `/admin/**` requires ADMIN, `/portal/**` requires USER,
except explicitly whitelisted public endpoints (login, register, verify-email,
forgot/reset-password, refresh). The refresh endpoints (`/admin/refresh`, `/portal/refresh`)
need no access token, but MUST authenticate with the HttpOnly refresh cookie and a required
custom anti-CSRF header. Schema changes MUST go through Flyway migrations
(`ddl-auto` = `validate`/`none`). Secrets come from environment variables only, never from git.

### III. Auth Security Baseline
These legacy defects MUST NOT recur, each enforced by a test:
- No privileged endpoint is public (admin creation requires an authenticated ADMIN or a
  one-time documented bootstrap).
- Entities are never serialized to clients; responses use DTOs and never expose password hashes.
- Verify/reset tokens are single-use, carry a `purpose` claim, are rejected as access tokens,
  and reset tokens are invalidated after a password change.
- Short-lived access tokens with refresh and logout/revoke support.
- Login, register and forgot-password are rate limited; the login limiter is keyed per role
  and fails closed when Redis is unavailable. Forgot-password responses never reveal whether
  an email exists.
- Errors use one consistent `{"error": "..."}` shape; unexpected errors never leak internals.
- No `System.out`; use SLF4J and never log secrets or tokens.

### IV. Frontend: apps/admin-portal and apps/user-portal
Vue 3 (Composition API, `<script setup>`) + Vuetify + TypeScript (strict) on the Vuexy
template. UI, layouts and components MUST be taken from `reference/vuexy-full`; do not
hand-build UI that Vuexy already provides. Use Pinia for auth state, a single typed API
client with interceptors, and route guards that check token validity and role. API base URL
comes from environment config, never hard-coded. The portals are independent apps sharing no
runtime code except through an explicit shared package.

### V. Simplicity & Scope
Scope is limited to auth: login, users, JWT, email flows. Products, orders, carts and uploads
from the legacy system are out of scope. Prefer the simplest design that passes the tests
(YAGNI); any added complexity MUST be justified in the plan.

## Technology Constraints
- Backend: Java 25 (LTS), Spring Boot 4.x, Spring Security, Spring Data JPA, Flyway, MySQL, Redis, jjwt, Maven.
- Frontend: Vue 3, Vuetify, TypeScript, Pinia, Vite, pnpm, Vitest; ESLint and type-check
  MUST pass.
- API contract: legacy paths (`/admin/login`, `/portal/register`, …) are the baseline;
  changes require a documented contract update and contract tests.

## Development Workflow
- Every feature goes through Spec Kit: specify → plan → tasks → implement.
- CI MUST run backend tests, frontend tests, lint and type-check; red CI blocks merge.
- Every PR states which tests were written first and verifies compliance with this constitution.

## Governance
This constitution supersedes other practices. Amendments require a PR describing the change,
rationale and impact on existing specs, and a version bump: MAJOR for removed/redefined
principles, MINOR for added or materially expanded principles, PATCH for clarifications.
All PRs and reviews MUST verify compliance; violations require written justification in the
plan's complexity section. Legacy reference lives in `docs/legacy/`.

**Version**: 1.0.2 | **Ratified**: 2026-12-07 | **Last Amended**: 2026-12-08
