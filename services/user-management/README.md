# user-management

Spring Boot service behind the admin portal. It provides admin sign-in, a temporary lockout after repeated
failures, rotating session renewal and sign-out.

- Spec, plan and contract: [`specs/001-admin-login/`](../../specs/001-admin-login/)
- API: [`contracts/admin-auth.openapi.yaml`](../../specs/001-admin-login/contracts/admin-auth.openapi.yaml)

| Endpoint | Auth | Purpose |
|---|---|---|
| `POST /admin/login` | public | Username + password; returns access token, sets the refresh cookie |
| `POST /admin/refresh` | refresh cookie + `X-Requested-With: admin-portal` | Rotates the refresh cookie, returns a new access token |
| `POST /admin/logout` | bearer | Revokes the current session, clears the cookie |
| `GET /admin/me` | bearer | Current admin profile |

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
| `ADMIN_CORS_ORIGIN` | The single portal origin allowed to call with credentials (default `http://localhost:5173`) |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | Profile `dev` only: creates the first admin on startup if `admins` is empty |

Fixed settings, in `application.yml` under `auth.*`:

- access token: 15 min
- refresh/session cap: 24 h
- lockout: 5 failures, then a 15 min lock
- refresh reuse grace: 10 s

Schema changes are Flyway migrations in `src/main/resources/db/migration`. `V1` mirrors the legacy `admins`
table and is skipped on an existing database (baseline). `V2` adds `admins.active`, a unique username and
`auth_audit_events`. Before pointing at an existing database, run the duplicate-username query in
[quickstart.md](../../specs/001-admin-login/quickstart.md). The legacy user-management app must not run against
the same database.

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
