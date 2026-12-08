# user-management

Spring Boot service behind the admin portal and the user portal. For each portal it provides sign-in, a temporary
lockout after repeated failures, rotating session renewal and sign-out. The two portals are separate realms:
different accounts (`admins` / legacy `users`), roles, lockout counters and refresh cookies.

- Admin portal: [`specs/001-admin-login/`](../../specs/001-admin-login/),
  API [`admin-auth.openapi.yaml`](../../specs/001-admin-login/contracts/admin-auth.openapi.yaml)
- User portal: [`specs/002-user-login/`](../../specs/002-user-login/),
  API [`user-auth.openapi.yaml`](../../specs/002-user-login/contracts/user-auth.openapi.yaml)

| Endpoint | Auth | Purpose |
|---|---|---|
| `POST /admin/login` | public | Username + password; returns access token, sets the refresh cookie |
| `POST /admin/refresh` | refresh cookie + `X-Requested-With: admin-portal` | Rotates the refresh cookie, returns a new access token |
| `POST /admin/logout` | bearer | Revokes the current session, clears the cookie |
| `GET /admin/me` | bearer | Current admin profile |
| `POST /portal/login` | public | Username + password of a legacy `users` row; 403 "Tài khoản chưa được kích hoạt" only after the password is verified |
| `POST /portal/refresh` | refresh cookie `user_refresh` + `X-Requested-With: user-portal` | Rotates the refresh cookie, returns a new access token |
| `POST /portal/logout` | bearer (role `USER`) | Revokes the current session, clears the cookie |
| `GET /portal/me` | bearer (role `USER`) | Current user profile |

`/admin/**` needs role `ADMIN` and `/portal/**` needs role `USER`; a token of one portal is refused by the other.

## Requirements

- Java 25 (the Maven Wrapper downloads Maven)
- MySQL 8 and Redis 7
- Docker, for the Testcontainers tests

## Configuration

Copy `.env.example` to `.env` (git-ignored) and fill it in. Never commit real values. Environment variables
override the file.

| Variable | Notes |
|---|---|
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD` | MySQL. The connection requires SSL (`sslMode=REQUIRED`) |
| `REDIS_HOST`, `REDIS_PORT` | Holds lockout counters and revoked sessions/tokens. If Redis is down, sign-in and renewal answer 503 |
| `JWT_SECRET` | At least 32 bytes, random. The app refuses to start otherwise |
| `ADMIN_CORS_ORIGIN` | Admin portal origin allowed to call with credentials (default `http://localhost:5173`) |
| `USER_CORS_ORIGIN` | User portal origin allowed to call with credentials (default `http://localhost:5174`) |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | Profile `dev` only: creates the first admin on startup if `admins` is empty |
| `MAILGUN_API_KEY`, `MAILGUN_DOMAIN` | Required. Mailgun credentials for password reset emails; mail is sent from `no-reply@<MAILGUN_DOMAIN>`. The app refuses to start if either is blank |
| `MAILGUN_BASE_URL` | Optional, default `https://api.mailgun.net` (EU: `https://api.eu.mailgun.net`) |
| `PORTAL_URL` | Required. User portal origin used to build reset links (`<PORTAL_URL>/reset-password#token=...`) |

Fixed settings, in `application.yml` under `auth.*`:

- access token: 15 min
- refresh/session cap: 24 h
- lockout: 5 failures, then a 15 min lock
- refresh reuse grace: 10 s

Schema changes are Flyway migrations in `src/main/resources/db/migration`. `V1` mirrors the legacy `admins`
table and is skipped on an existing database (baseline). `V2` adds `admins.active`, a unique username and
`auth_audit_events`. `V3` mirrors the legacy `users` table (skipped where it exists). `V4` renames
`auth_audit_events.admin_id` to `account_id` and adds `account_type`. The legacy `users` table is only read, never
written. Before pointing at an existing database, run the duplicate-username query in
[quickstart.md](../../specs/001-admin-login/quickstart.md). The legacy user-management app must not run against
the same database.

## Deploying 002 (user portal)

Refresh tokens now carry a `role` claim, and tokens without one are refused. After this release is deployed,
**every admin has to sign in once more**; nothing else changes for them.

## Run

```bash
./mvnw spring-boot:run                                          # uses .env
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run               # also bootstraps the first admin
```

## Test

```bash
./mvnw verify
```

`verify` runs:

- unit and MockMvc tests (Surefire)
- `*IT` integration tests (Failsafe)

The Redis-backed unit tests and all `*IT` tests start MySQL/Redis with Testcontainers, so Docker must be running.
Tests never read `.env` and never touch a real database.
