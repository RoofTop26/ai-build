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
| `PORTAL_URL` | Required, an absolute `http(s)` URL with a host (checked at startup). User portal origin used to build reset links (`<PORTAL_URL>/reset-password#token=...`) |

Fixed settings, in `application.yml` under `auth.*`:

- access token: 15 min
- refresh/session cap: 24 h
- lockout: 5 failures, then a 15 min lock
- refresh reuse grace: 10 s

Schema changes are Flyway migrations in `src/main/resources/db/migration`. `V1` mirrors the legacy `admins`
table and is skipped on an existing database (baseline). `V2` adds `admins.active`, a unique username and
`auth_audit_events`. `V3` mirrors the legacy `users` table (skipped where it exists). `V4` renames
`auth_audit_events.admin_id` to `account_id` and adds `account_type`. `V5` adds `users.email_verified` (`FALSE` by
default for new rows; every existing row is set to `TRUE`). The legacy `users` table is written only by a password
reset, which updates `password`, `email_verified`, `status` and `updated_at` of that one row; any later feature that
creates or disables users must set `email_verified` (see [data-model.md](../../specs/002-user-login/data-model.md)).
Before pointing at an existing database, run the duplicate-username query in
[quickstart.md](../../specs/001-admin-login/quickstart.md). The legacy user-management app must not run against
the same database.

## Deploying 002 (user portal)

Refresh tokens now carry a `role` claim, and tokens without one are refused. After this release is deployed,
**every admin has to sign in once more**; nothing else changes for them.

## Forgot / reset password (user portal)

Flow: `/forgot-password` -> mail with `<PORTAL_URL>/reset-password#token=...` -> `/reset-password` -> `/login?reset=1`.

| Endpoint | Result |
|---|---|
| `POST /portal/forgot-password` `{email}` | `202` with a neutral body (unknown email, per-email limit and mail failure look the same), or `429` + `Retry-After` (per-IP limit), or `503` (Redis unavailable); `400` for a malformed email |
| `POST /portal/reset-password` `{token, newPassword}` | `204`; `400` for an invalid/expired/used token or an invalid password; `503` when Redis is unavailable (the reset is rolled back) |

Contract: [user-auth.openapi.yaml](../../specs/002-user-login/contracts/user-auth.openapi.yaml).

- Rate limits (Redis): 10 requests per IP per hour (`429`), and one mail per email per 60 s (silent; fails closed
  if Redis is down).
- The token is a signed JWT (`typ=reset`) valid for 15 min. It carries a fingerprint of the current password hash, so
  it is single-use and dies on any password change. Several requested links stay valid until one is used.
- A successful reset sets `users.email_verified = true` (activating an `INACTIVE` user who never confirmed their
  email), and revokes every portal session of that user: it stores a cut-off `revoked:account:USER:<id>` =
  `ms:<epochMillis>` (older deployments wrote plain epoch seconds, still read as the end of that second) for 24 h.
  The cut-off is written inside the reset transaction (a Redis error rolls the reset back, `503`) and again after
  commit at the commit time; a stored cut-off is never lowered. A sign-in whose password check started at or before
  the cut-off is refused like a wrong password (it may have checked the old hash), without counting towards the
  lockout.
- Tokens are compared with the cut-off by their `iat`, which has whole-second precision, and a token issued in the
  cut-off's second is refused. So a sign-in in the **same second as the reset** may get a session that is refused
  right away (`401`); signing in again a moment later works. This is accepted.
- Auditing: `PASSWORD_RESET_REQUESTED` is written for each request that passes both limits (known or unknown email),
  `PASSWORD_RESET` / `PASSWORD_RESET_FAILED` for each reset attempt. Requests answered `429` by the per-IP limit and
  requests suppressed by the per-email cooldown are not audited, so a flood of requests cannot flood the audit table.
- Client IP: the per-IP limit uses the connection's remote address; `X-Forwarded-For` is deliberately **not**
  trusted (`server.forward-headers-strategy` is not set), because trusting it without a known proxy list would let any
  client pick its own IP and bypass the limit. Behind a reverse proxy or load balancer, every client therefore shares
  the proxy's single bucket (10 requests per hour for everyone). Deployers must configure forwarded-header handling
  with their trusted proxies for their topology (for example Tomcat's `RemoteIpValve` with `internal-proxies`, or
  `server.forward-headers-strategy=native` only when the proxy overwrites the header and the service is reachable
  only through it).
- Mailgun click and open tracking are turned off per message (`o:tracking=no`), so the link is not rewritten through
  Mailgun's tracking domain.
- Mail goes through Mailgun (`MAILGUN_API_KEY`, `MAILGUN_DOMAIN`, `PORTAL_URL`; see Configuration). No mail is sent
  from tests.

## Manual checks

Real-Mailgun check of password reset. Needs credentials, so it is run by a person, not in CI.

1. Put real `MAILGUN_API_KEY`, `MAILGUN_DOMAIN` and `PORTAL_URL` in `.env`, and start Redis, MySQL and the service
   (plus the user portal on `PORTAL_URL`).
2. Pick a test user whose email you own and request a reset at `/forgot-password`.
3. The mail arrives, and its link opens `/reset-password`.
4. Set a new password: the page goes to `/login?reset=1`, and the new password signs in.
5. The old password no longer signs in, and sessions opened before the reset are cut off.

Result (2026-12-09, Mailgun sandbox domain, local portal): steps 1–4 passed, and the old password was refused.
The cut-off of sessions opened before the reset was not exercised by hand; `PasswordResetFlowIT` covers it.
With a sandbox domain, mail only reaches the recipients authorised in Mailgun.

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
