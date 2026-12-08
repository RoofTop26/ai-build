# Design: User Portal Forgot / Reset Password (003)

**Date**: 2026-12-08 · **Branch**: `003-user-forgot-password` (from `002-user-login`) · **Status**: Draft, awaiting approval

Builds on [002-user-login](../../../specs/002-user-login/) (spec, plan, data model, contract) and the
[constitution](../../../.specify/memory/constitution.md). Next step after approval: an implementation plan with
the superpowers writing-plans skill (this feature follows the superpowers workflow only, not Spec Kit).

## 1. Intent

A user of the user portal who has forgotten their password can get back in on their own: they enter their email,
receive a link by email (real delivery through Mailgun), and choose a new password. Today they have no way back
in, and nobody can help them.

Admins are **not** covered: the `admins` table has no email, and no admin reset is planned for now.

## 2. Goals, non-goals, anti-goals

**Goals**
- Self-service reset for users who have an email on file, with mail that really arrives (Mailgun account and
  domain from the legacy project, which already delivered mail).
- A user who registered but never confirmed their email (status `INACTIVE`, `email_verified = false`) is activated
  by a successful reset, because opening the link proves they own the email.
- Behavior consistent with 001/002: Vietnamese UI from Vuexy, `{"error": "..."}` errors, fail closed on Redis
  outage, audit events, test-first.

**Non-goals**
- Admin password reset; registration; email verification (resend, verify page); change password while signed in;
  profile. Separate features.
- Users without an email (e.g. created in the legacy back-office) cannot use this feature.

**Anti-goals** (a failure even if it "works")
- The response, its timing or the UI reveals whether an email is registered.
- A user deliberately disabled by an admin can re-enable their account through this flow.
- A reset link works twice, works after the password changed, or works as an access token.
- A reset token lands in server logs, the `Referer` header or application logs.

## 3. Constraints

- Constitution II/III: public endpoints `POST /portal/forgot-password`, `POST /portal/reset-password` (legacy
  paths); reset tokens carry a `purpose` claim, are single-use, rejected as access tokens and invalidated by a
  password change; forgot-password is rate limited; responses never reveal whether an email exists; Mailgun via
  `HttpClient` with timeouts; Mailgun always faked in tests; secrets from env only; schema via Flyway.
- The legacy app is **retired for good** (confirmed by the user, 2026-12-08); it will never write to this DB again.
  Decision 2 relies on it: from now on, **every feature that creates or disables a user MUST set
  `email_verified` correctly** (a user disabled on purpose is `INACTIVE` with `email_verified = true`; a newly
  registered user is `email_verified = false` until confirmed). Record this rule in the data model so later
  features (registration, admin user management) follow it.
- Depends on 002 being implemented (User entity, `/portal` security rules, user-portal auth store and API client,
  session revocation). Implementation starts only after 002 is done; this branch is rebased onto it.

## 4. Approaches considered (token in the reset link)

| | Approach | Trade-off |
|---|---|---|
| **A (chosen)** | Signed JWT (`TokenService`), `typ=reset`, `purpose=reset`, 15 min, carrying a fingerprint of the user's current password hash | Matches the constitution's "purpose claim" literally; single-use and "invalid after password change" both follow from the fingerprint (BCrypt re-salts on every change), no storage. Cannot revoke one link while the password is unchanged: several requested links all stay valid until one is used or they expire. |
| B | Random token, SHA-256 hash in Redis with TTL, `GETDEL` | Can revoke older links; but deviates from "purpose claim" (needs justification), adds a Redis dependency, and a Redis flush kills sent links. |
| C | `password_reset_tokens` table in MySQL | Most durable and auditable; extra table, migration and cleanup job; against principle V (simplicity). |

User picked **A**.

## 5. Decisions made with the user

1. **Scope**: user portal only, after 002 user login (direction 3 of the brainstorm).
2. **Inactive users (option C2)**: add `users.email_verified`. A successful reset sets `email_verified = true` and,
   if the user is `INACTIVE` and was **not** email-verified, sets `status = ACTIVE`. An `INACTIVE` user who is
   already email-verified (i.e. disabled on purpose) can reset the password but stays `INACTIVE`.
3. **Existing data**: the migration sets `email_verified = TRUE` for every existing row (we cannot tell
   unverified users from disabled ones, so all existing `INACTIVE` users are treated as disabled). The column
   default for new rows is `FALSE`. Consequence, accepted: today nobody is auto-activated; it takes effect for
   users created after the migration (by the future registration feature).
4. **Mail**: real delivery through the legacy Mailgun account; env vars `MAILGUN_API_KEY`, `MAILGUN_DOMAIN`,
   `PORTAL_URL` as in legacy; sender `no-reply@<MAILGUN_DOMAIN>`.
5. **Token approach A** (section 4).

## 6. Design

### 6.1 Flow

```
/login ──"Quên mật khẩu?"──▶ /forgot-password ──POST /portal/forgot-password {email}──▶ 202 (always the same)
                                                         │ (async, only if an eligible user exists)
                                                         ▼
                              Mailgun mail: ${PORTAL_URL}/reset-password#token=<jwt>
                                                         │
/reset-password ──reads #token, strips it from the URL──▶ form (new password ×2)
       ──POST /portal/reset-password {token, newPassword}──▶ 204 ──▶ /login?reset=1 ("Đặt lại mật khẩu thành công…")
                                                         └──▶ 400 invalid/expired/used link ──▶ message + link to /forgot-password
```

### 6.2 API (contract additions to `user-auth.openapi.yaml`)

**`POST /portal/forgot-password`** — public. Body `{ "email": string }` (trimmed, valid format, ≤ 255).
- `202` with `{ "message": "Nếu email đã được đăng ký, bạn sẽ nhận được hướng dẫn đặt lại mật khẩu." }` in
  every case that depends on the email: unknown email, per-email rate limit hit, mail failure.
- `400` only for a malformed body/email (no account lookup involved, so nothing is revealed).
- `429` with `Retry-After` when the **per-IP** limit is hit (section 6.3; does not depend on the email, so it
  reveals nothing).
- `503` when Redis is unavailable (fail closed; independent of whether the email exists).

**`POST /portal/reset-password`** — public. Body `{ "token": string, "newPassword": string }`.
- `newPassword`: at least 6 characters (legacy rule) and at most 72 bytes UTF-8 (BCrypt); violations → `400`.
- `204` on success.
- `400 {"error": "Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn"}` for any token problem: bad signature,
  expired, wrong `typ`/`purpose`, unknown user, fingerprint mismatch (already used or password changed).

Both are added to the `/portal/**` permit list next to `/portal/login` and `/portal/refresh`.

### 6.3 Request handling (`forgot-password`)

1. Validate the email. Normalize: `trim` + lower-case.
2. Per-IP limit *(builder-check call)*: at most 10 requests per IP per hour, key `user-forgot-ip:<ip>`
   (`INCR` + `EXPIRE`); over the limit → `429` + `Retry-After`. Protects the shared Mailgun quota and real
   users from a script cycling through known addresses.
3. Per-email limit: key `user-forgot:<normalized email>`, `SET NX` with 60 s TTL. If the key exists, stop
   silently (still `202`). Any Redis error in steps 2–3 → `503`.
4. Look up the user by email (`LOWER(TRIM(email))`). Stop silently (still `202`) if none. Every user found gets
   a mail, whatever their status or password *(builder-check call)*:
   - `INACTIVE` users who are email-verified (disabled on purpose) get the mail and may change their password,
     but stay `INACTIVE` (decision 2).
   - Users with a NULL password but an email may set a password through the link: opening it proves ownership of
     the email, which is all a reset ever proves. (Legacy back-office users normally have no email, so this is rare.)
   - A NULL `status` is treated like `INACTIVE` (as 002 does).
5. Issue the reset token and hand the mail to the async sender; return `202` immediately.
6. Audit `PASSWORD_RESET_REQUESTED` with `account_type=USER`, `account_id` when found (null otherwise), IP; never
   the token.

The response must not depend on step 4 in content or timing: the mail is sent after the response, the lookup is
one indexed query on every path.

### 6.4 Reset token

Claims: `sub` (user id), `typ=reset`, `purpose=reset`, `pwf`, `jti`, `iat`, `exp` (15 min). `pwf` = base64url of
the first 16 bytes of SHA-256 over the stored password hash (empty string when the password is NULL). Signed with
the existing `JWT_SECRET` through `TokenService` (new `issueReset` / `parseReset`).

- `parseAccess` / `parseRefresh` already reject any `typ` other than their own, so a reset token used as a bearer
  or refresh token is rejected (tests must prove it).
- Validation on reset: signature, `exp`, `typ` and `purpose`, user exists, `pwf` equals the fingerprint of the
  **current** hash. Then the password changes, so the same token (and every other outstanding link) fails.

### 6.5 Successful reset (one transaction)

- `password = BCrypt(newPassword)`, `updated_at = now`.
- `email_verified = true`; if `status` is `INACTIVE` or NULL and `email_verified` was false → `status = ACTIVE`.
- Revoke **all** sessions of that user (portal sessions on every device): new Redis key
  `revoked:account:USER:<id>` = reset instant, TTL 24 h (the maximum refresh lifetime). The JWT filter and the
  refresh path reject user tokens whose `iat` is not after that instant. (002 only revokes single `sid`s.)
- Clear the user's login lockout keys (`user-login:fail|lock:<username>`).
- Audit `PASSWORD_RESET`; on a rejected token audit `PASSWORD_RESET_FAILED` (account id if known).

### 6.6 Mail sending

- `MailSender` interface; `MailgunMailSender` posts to `${MAILGUN_BASE_URL:https://api.mailgun.net}/v3/{domain}/messages`
  with Basic auth `api:<key>`, form fields `from`, `to`, `subject`, `text`, `html`, using `java.net.http.HttpClient`
  with connect timeout 5 s and request timeout 10 s.
- Called through `@Async` on a bounded executor (e.g. core 2, queue 100); a full queue or a Mailgun error is
  logged (SLF4J, recipient domain at most, never the token or link) and dropped — the user can request again.
- Mail in Vietnamese: subject "Đặt lại mật khẩu", short text + simple HTML with the link, validity "15 phút",
  and "Nếu bạn không yêu cầu, hãy bỏ qua email này."
- Config: `MAILGUN_API_KEY`, `MAILGUN_DOMAIN`, `PORTAL_URL` required outside tests (startup fails with a clear
  message if missing); `MAILGUN_BASE_URL` optional (EU region).

### 6.7 Data

New Flyway migration (next free version after 002, e.g. `V5__user_email_verified.sql`):

```sql
ALTER TABLE users ADD COLUMN email_verified boolean NOT NULL DEFAULT FALSE;
UPDATE users SET email_verified = TRUE;
```

The `users` entity (read-only in 002) gains writable `password`, `status`, `emailVerified`, `updatedAt`.
Audit `event_type` gains `PASSWORD_RESET_REQUESTED`, `PASSWORD_RESET`, `PASSWORD_RESET_FAILED`. Redis gains
`user-forgot:<email>` (60 s) and `revoked:account:USER:<id>` (24 h).

### 6.8 Frontend (`apps/user-portal`)

- `pages/forgot-password.vue` from `reference/vuexy-full/src/pages/forgot-password.vue` (auth-v2 layout and
  illustration): email field, "Gửi liên kết đặt lại", back link to `/login`. After submit, always show the neutral
  message and disable the button for 60 s.
- `pages/reset-password.vue` from `reference/vuexy-full/src/pages/pages/authentication/reset-password-v2.vue`:
  reads `token` from `location.hash`, removes it with `history.replaceState`, new password + confirm (match and
  6-char minimum checked client-side), submit → `/login?reset=1`. No token or 400 → error alert with a link to
  `/forgot-password`.
- `login.vue`: restore the Vuexy "Quên mật khẩu?" link (002 removed it) and show a success alert for `?reset=1`.
- Both pages `meta.public`; `/forgot-password` redirects a signed-in user home like `/login`; `/reset-password`
  stays reachable and clears any local session after success.
- Store/API: `requestPasswordReset(email)`, `resetPassword(token, newPassword)` through the existing API client
  (no refresh-and-retry on these endpoints).

### 6.9 Testing (test-first, per constitution I)

- Unit: token issue/parse (`typ`, `purpose`, expiry, fingerprint mismatch, rejected by `parseAccess`/`parseRefresh`);
  reset service (activation rules for the four `status × email_verified` combinations, session cut-off, lockout
  cleared); rate limiter (60 s, fail closed).
- Web (MockMvc): identical `202` body for known/unknown/rate-limited emails; `400` validation incl. 72-byte rule;
  `503` on Redis down; reset token as bearer → `401`.
- Integration (Testcontainers MySQL + Redis, fake `MailSender` capturing mails): request → captured link → reset →
  login with the new password; reuse of the link → `400`; old access/refresh tokens → `401`; migration sets
  existing rows verified, new rows default false.
- `MailgunMailSender` against a local HTTP stub (request shape, auth header, timeout handling).
- Timing: median response for known vs unknown email within the 002 tolerance (< 50 ms difference).
- Vitest: both pages (validation, neutral message, cooldown, hash token read and stripped, error states, Vietnamese
  texts), login success alert and link.
- Manual (quickstart): a real mail arrives through Mailgun and the link works end to end.

## 7. Left to the builder

- Exact class names and package placement (follow 002's `auth/`, `user/` layout); executor sizing.
- Where the session cut-off check lives (filter vs. a revocation service method), as long as access and refresh
  paths both enforce it and Redis errors fail closed.
- HTML mail markup; HTTP stub library for the Mailgun test (prefer no new dependency).
