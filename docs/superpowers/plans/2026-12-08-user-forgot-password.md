# User Portal Forgot / Reset Password Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A user of the user portal who forgot their password receives a reset link by email (Mailgun) and sets a new password; a never-verified account is activated by it.

**Architecture:** Two public endpoints `/portal/forgot-password` and `/portal/reset-password` in `services/user-management`, backed by a stateless reset JWT bound to a fingerprint of the current password hash, Redis rate limits, an async Mailgun sender and an account-wide session cut-off. Two Vuexy pages in `apps/user-portal`.

**Tech Stack:** Java 25, Spring Boot 4.x (Web MVC, Security, Data JPA, Data Redis, Validation, Flyway), jjwt, `java.net.http.HttpClient`; Vue 3 + Vuetify (Vuexy), Pinia, ofetch; JUnit 5, MockMvc, Testcontainers (MySQL 8.4, Redis 7), Vitest.

**Spec:** [docs/superpowers/specs/2026-12-08-user-forgot-password-design.md](../specs/2026-12-08-user-forgot-password-design.md) (section numbers below refer to it). Builds on the finished `002-user-login` code.

## Global Constraints

- Every behavior starts with a failing test (constitution I). Mailgun is always faked in tests.
- Errors use `{"error": "..."}` (`ErrorResponse`); never log tokens, links, passwords or hashes (SLF4J only).
- Redis errors fail closed: `ServiceUnavailableException` → 503.
- Reset token: `typ=reset`, `purpose=reset`, `pwf`, `sub`, `jti`, `iat`, `exp` = 15 min; signed with the existing `JWT_SECRET`.
- Forgot-password neutral body (exact): `{"message":"Nếu email đã được đăng ký, bạn sẽ nhận được hướng dẫn đặt lại mật khẩu."}` with status 202.
- Invalid link message (exact): `Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn` (400).
- Per-IP limit message (exact): `Bạn đã gửi quá nhiều yêu cầu. Vui lòng thử lại sau.` (429 + `Retry-After`).
- Limits: per email 1 request / 60 s (silent); per IP 10 requests / 1 h (429).
- New password: ≥ 6 characters, ≤ 72 bytes UTF-8.
- Env: `MAILGUN_API_KEY`, `MAILGUN_DOMAIN`, `PORTAL_URL` required; `MAILGUN_BASE_URL` optional, default `https://api.mailgun.net`. Sender `no-reply@<MAILGUN_DOMAIN>`. Link `${PORTAL_URL}/reset-password#token=<jwt>`.
- UI from `reference/vuexy-full`, all texts Vietnamese; illustrations already in `apps/user-portal/src/assets/images/pages/`.
- Paths below: `BE` = `services/user-management/src/main/java/com/example/usermanagement`, `BT` = `services/user-management/src/test/java/com/example/usermanagement`, `UP` = `apps/user-portal`.
- Backend commands run in `services/user-management`. Unit/web: `./mvnw -q test -Dtest=<Class>`. Integration: `./mvnw -q verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=<Class>`. Frontend in `apps/user-portal`: `pnpm vitest run <file>`.

## Review Focus

1. **Email typed with different case or spaces** (`"  Alice@Example.COM "`) must reach the same account and share the same 60 s limit → Task 1 (repository) and Task 5 (limiter key).
2. **Two links requested, the newer used first**: the older link must then fail with the invalid-link 400 → Task 7.
3. **Reset link opened in a browser where another user is signed in**: reset succeeds and the local session is cleared → Task 10.
4. **Mailgun slow or down**: `/portal/forgot-password` still answers 202 at once, the failure is logged without the link → Task 4 (timeout) and Task 6 (mailer swallows).
5. **Mail client drops the `#token` fragment** (page opened without a token): show the invalid-link message and a link to `/forgot-password`, send nothing → Task 10.

---

### Task 1: `users.email_verified` and a writable `User`

**Files:**
- Create: `services/user-management/src/main/resources/db/migration/V5__user_email_verified.sql`
- Modify: `BE/user/User.java`, `BE/user/UserRepository.java`
- Test: `BT/integration/MigrationIT.java`, `BT/unit/UserPasswordResetTest.java`, `BT/integration/UserRepositoryIT.java`

**Interfaces:**
- Produces: `User.getEmail(): String`, `User.isEmailVerified(): boolean`, `User.applyPasswordReset(String newHash, LocalDateTime now): void`; `UserRepository.findByNormalizedEmail(String email): Optional<User>`, `UserRepository.save(User user): User`.

- [ ] **Step 1: Write the failing tests**
  - `MigrationIT`: on a DB with pre-existing `users` rows (ACTIVE and INACTIVE), after migration every row has `email_verified = 1`; a row inserted afterwards without the column gets `0`.
  - `UserPasswordResetTest` (plain unit, set fields with `ReflectionTestUtils`), table of `status × emailVerified` → after `applyPasswordReset("h", t)`:

    | before status | before verified | after status | after verified |
    |---|---|---|---|
    | INACTIVE | false | ACTIVE | true |
    | null | false | ACTIVE | true |
    | INACTIVE | true | INACTIVE | true |
    | ACTIVE | false | ACTIVE | true |

    and `getPassword() == "h"`, `updatedAt == t` in every row.
  - `UserRepositoryIT`: `findByNormalizedEmail("  Alice@Example.COM ")` finds the row stored as `alice@example.com`; unknown email → empty; rows with NULL email never match.
- [ ] **Step 2: Run them, expect FAIL** (missing column / methods).
- [ ] **Step 3: Implement**
  - V5: `ALTER TABLE users ADD COLUMN email_verified boolean NOT NULL DEFAULT FALSE;` then `UPDATE users SET email_verified = TRUE;` (unquoted identifiers, ANSI_QUOTES server).
  - `User`: drop `@Immutable`; map `email`, `email_verified` (`boolean emailVerified`), `updated_at` (`LocalDateTime updatedAt`, `updatable = true`); keep it never serialized. `applyPasswordReset` implements the table above.
  - `UserRepository`: `@Query("select u from User u where lower(trim(u.email)) = lower(trim(:email))")` and `save`.
- [ ] **Step 4: Run Task 1 tests and the whole 002 suite (`./mvnw -q verify`), expect PASS** (Hibernate `validate` must accept the mapping).
- [ ] **Step 5: Commit** `feat(user-reset): email_verified column and writable user`

### Task 2: Reset token in `TokenService`

**Files:**
- Create: `BE/auth/PasswordFingerprint.java`
- Modify: `BE/auth/TokenService.java`
- Test: `BT/unit/TokenServiceTest.java`, `BT/unit/PasswordFingerprintTest.java`

**Interfaces:**
- Produces: `PasswordFingerprint.of(String passwordHash): String` (base64url, no padding, of the first 16 bytes of SHA-256 over the UTF-8 hash; `null` hash → fingerprint of `""`); `TokenService.issueReset(long userId, String fingerprint): IssuedToken`; `TokenService.parseReset(String token): ResetClaims`; `record ResetClaims(long accountId, String fingerprint, String tokenId, Instant expiresAt)`; `AccessClaims` and `RefreshClaims` gain a last component `Instant issuedAt`.

- [ ] **Step 1: Write the failing tests**
  - `issueReset` → `parseReset` round-trips `accountId` and `fingerprint`; `expiresAt == now + 15 min` (injected clock).
  - `parseReset` throws `InvalidTokenException` for: expired (clock + 15 min + 1 s), tampered signature, an access token, a refresh token, a token with `typ=reset` but `purpose` missing.
  - `parseAccess(resetToken)` and `parseRefresh(resetToken)` throw `InvalidTokenException`.
  - `parseAccess` / `parseRefresh` expose `issuedAt` equal to the issuing instant truncated to seconds.
  - `PasswordFingerprint.of` is stable for the same hash, differs for two BCrypt hashes of the same password, and is 22 characters.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.** Reset TTL is a constructor-injected `Duration` from `PasswordResetProperties.tokenTtl()` (the record is created here in `BE/config/PasswordResetProperties.java`: `@ConfigurationProperties("password-reset") record PasswordResetProperties(Duration tokenTtl, Duration emailCooldown, int ipMaxRequests, Duration ipWindow)`, registered with `@EnableConfigurationProperties` where `AuthProperties` is, values in `application.yml`: `15m`, `60s`, `10`, `1h`). Claim names: `typ`, `purpose`, `pwf`.
- [ ] **Step 4: Run `TokenServiceTest`, `PasswordFingerprintTest` and the full suite, expect PASS.**
- [ ] **Step 5: Commit** `feat(user-reset): reset token bound to the password fingerprint`

### Task 3: Account-wide session cut-off

**Files:**
- Modify: `BE/auth/SessionRevocationService.java`, `BE/auth/JwtAuthenticationFilter.java`, `BE/auth/AuthService.java`
- Test: `BT/unit/SessionRevocationServiceTest.java`, `BT/web/RevokedSessionAccessTest.java`, `BT/unit/AuthServiceRefreshCutoffTest.java`

**Interfaces:**
- Consumes: `AccessClaims.issuedAt()`, `RefreshClaims.issuedAt()` (Task 2).
- Produces: `SessionRevocationService.revokeAllSessions(AccountRealm realm, long accountId): void`; `SessionRevocationService.isRevokedByCutoff(AccountRealm realm, long accountId, Instant issuedAt): boolean`.

- [ ] **Step 1: Write the failing tests**
  - `revokeAllSessions` writes `revoked:account:<ROLE>:<id>` = cut-off epoch **seconds** with TTL = `refreshTokenTtl` (24 h).
  - `isRevokedByCutoff`: `true` when `issuedAt.getEpochSecond() <= cutoff`, `false` when after or when no key; a different realm or id is unaffected; Redis error → `ServiceUnavailableException`.
  - Web: an access token issued before the cut-off → 401 on `GET /portal/me`; one issued after → 200.
  - `AuthService.refresh(USER, …)` with a refresh token issued before the cut-off → `RefreshRejectedException(true)` and the session revoked.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.** The filter calls `isRevokedByCutoff(AccountRealm.fromRole(claims.role()), claims.accountId(), claims.issuedAt())` next to the existing `isSessionRevoked`; `AuthService.refresh` checks it right after the `sid` check and treats it like a revoked session.
- [ ] **Step 4: Run Task 3 tests and the full suite, expect PASS.**
- [ ] **Step 5: Commit** `feat(user-reset): revoke every session of an account`

### Task 4: Mailgun sender

**Files:**
- Create: `BE/mail/MailMessage.java`, `BE/mail/MailSender.java`, `BE/mail/MailgunProperties.java`, `BE/mail/MailgunMailSender.java`
- Modify: `services/user-management/src/main/resources/application.yml`, `services/user-management/pom.xml` (surefire **and** failsafe `systemPropertyVariables`), `services/user-management/.env.example`, `services/user-management/README.md`
- Test: `BT/unit/MailgunMailSenderTest.java`

**Interfaces:**
- Produces: `record MailMessage(String to, String subject, String text, String html)`; `interface MailSender { void send(MailMessage message); }` (throws `MailDeliveryException extends RuntimeException` on failure); `@ConfigurationProperties("mailgun") record MailgunProperties(String apiKey, String domain, URI baseUrl, String portalUrl)`.

- [ ] **Step 1: Write the failing tests** against a JDK `com.sun.net.httpserver.HttpServer` on a random port (no new dependency):
  - POST to `/v3/<domain>/messages`, header `Authorization: Basic base64("api:<key>")`, `Content-Type: application/x-www-form-urlencoded`, form fields `from=no-reply@<domain>`, `to`, `subject`, `text`, `html` (URL-encoded, Vietnamese preserved).
  - Non-2xx → `MailDeliveryException`; a stub that sleeps past the request timeout → `MailDeliveryException` within ~10 s (use a 1 s timeout in the test through a package-private constructor taking `Duration requestTimeout`).
  - Constructing with blank `apiKey`, `domain` or `portalUrl` → `IllegalStateException` naming the missing variable.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** with `HttpClient` (connect timeout 5 s, request timeout 10 s). `application.yml`: `mailgun.api-key: ${MAILGUN_API_KEY:}`, `domain: ${MAILGUN_DOMAIN:}`, `base-url: ${MAILGUN_BASE_URL:https://api.mailgun.net}`, `portal-url: ${PORTAL_URL:}`. `pom.xml` test properties: `MAILGUN_API_KEY=test-key`, `MAILGUN_DOMAIN=test.invalid`, `PORTAL_URL=http://localhost:5174` (so every existing context still starts; no test ever reaches `test.invalid` because flows mock `MailSender`). Document the four variables in `.env.example` (names only) and README.
- [ ] **Step 4: Run the test and the full suite, expect PASS.**
- [ ] **Step 5: Commit** `feat(user-reset): Mailgun mail sender`

### Task 5: Forgot-password rate limits

**Files:**
- Create: `BE/passwordreset/ForgotPasswordLimiter.java`, `BE/passwordreset/TooManyRequestsException.java`
- Test: `BT/unit/ForgotPasswordLimiterTest.java` (Testcontainers Redis, same setup as `LoginAttemptServiceTest`)

**Interfaces:**
- Consumes: `PasswordResetProperties` (Task 2).
- Produces: `ForgotPasswordLimiter.checkIp(String ip): void` (throws `TooManyRequestsException(Duration retryAfter)`); `ForgotPasswordLimiter.tryAcquireEmail(String normalizedEmail): boolean` (false = still cooling down).

- [ ] **Step 1: Write the failing tests:** the 11th `checkIp` within the window throws with `retryAfter` > 0 and ≤ the window, a different IP is unaffected; `tryAcquireEmail` true then false within 60 s, true again after the cooldown (construct the limiter with `emailCooldown` = 1 s and `ipWindow` = 2 s in this test); keys are `user-forgot-ip:<ip>` and `user-forgot:<email>`; Redis stopped → `ServiceUnavailableException` from both.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement:** IP = Lua `INCR` + `EXPIRE` on first hit (as `LoginAttemptService`), retry-after from `PTTL`; email = `SET NX PX`.
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(user-reset): forgot-password rate limits`

### Task 6: `PasswordResetService` and async mailer

**Files:**
- Create: `BE/passwordreset/PasswordResetService.java`, `BE/passwordreset/PasswordResetMailer.java`, `BE/passwordreset/InvalidResetTokenException.java`, `BE/config/AsyncConfig.java`
- Modify: `BE/audit/AuditEventType.java` (add `PASSWORD_RESET_REQUESTED`, `PASSWORD_RESET`, `PASSWORD_RESET_FAILED`; each ≤ 30 chars for `event_type varchar(30)`)
- Test: `BT/unit/PasswordResetServiceTest.java`, `BT/unit/PasswordResetMailerTest.java`

**Interfaces:**
- Consumes: Tasks 1–5.
- Produces: `PasswordResetService.requestReset(String email, String ip): void`; `PasswordResetService.resetPassword(String token, String newPassword, String ip): void` (throws `InvalidResetTokenException`); `PasswordResetMailer.sendResetLink(String to, String token): void` (`@Async("mailExecutor")`).

- [ ] **Step 1: Write the failing tests** (mocks for repository, limiter, mailer, revocations, audit; real `TokenService` and `BCryptPasswordEncoder(4)`):
  - `requestReset`: calls `checkIp` first; normalizes email (`trim`, lower-case) before `tryAcquireEmail`; cooling down → no lookup, no mail; unknown email → no mail; found user (any status, NULL password included) → `mailer.sendResetLink(user.getEmail(), token)` where `parseReset(token).fingerprint()` equals `PasswordFingerprint.of(user.getPassword())`; audit `PASSWORD_RESET_REQUESTED` with `AccountRealm.USER`, account id or null, no username.
  - `resetPassword`: success → `user.applyPasswordReset(bcrypt(newPassword), now)` saved, `revokeAllSessions(USER, id)`, `LoginAttemptService.recordSuccess(USER, username)` (clears the lock), audit `PASSWORD_RESET`; a second call with the same token → `InvalidResetTokenException` (fingerprint changed); bad token / unknown user / fingerprint mismatch → `InvalidResetTokenException` and audit `PASSWORD_RESET_FAILED`.
  - Mailer: builds subject `Đặt lại mật khẩu`, text and HTML containing `<portalUrl>/reset-password#token=<token>`, `15 phút` and `Nếu bạn không yêu cầu, hãy bỏ qua email này.`; a `MailDeliveryException` from `MailSender` is caught and logged at WARN with the recipient's domain only (assert the log line contains neither the token nor the local part).
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.** `resetPassword` is `@Transactional`. `AsyncConfig`: `@EnableAsync`, bean `mailExecutor` = `ThreadPoolTaskExecutor` core 2, max 2, queue 100, `AbortPolicy`; the mailer catches `TaskRejectedException` at the call site in `requestReset` and logs it (request still succeeds). `now` comes from the injected `Clock`, converted with `ZoneId.of("Asia/Ho_Chi_Minh")` (matches the JDBC `serverTimezone`).
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(user-reset): reset service and async mailer`

### Task 7: Endpoints, security and end-to-end flow

**Files:**
- Create: `BE/passwordreset/PasswordResetController.java`, `BE/passwordreset/dto/ForgotPasswordRequest.java`, `BE/passwordreset/dto/ResetPasswordRequest.java`, `BE/passwordreset/dto/MessageResponse.java`
- Modify: `BE/config/SecurityConfig.java` (permit `POST /portal/forgot-password`, `/portal/reset-password`), `BE/error/GlobalExceptionHandler.java`
- Test: `BT/web/PasswordResetControllerTest.java`, `BT/web/SecurityRulesTest.java`, `BT/integration/PasswordResetFlowIT.java`, `BT/integration/TimingParityIT.java`, `BT/web/LogHygieneTest.java`

**Interfaces:**
- Consumes: `PasswordResetService` (Task 6).
- Produces: HTTP contract of design §6.2. `ForgotPasswordRequest(@NotBlank @Email @Size(max = 255) String email)`; `ResetPasswordRequest(@NotBlank String token, @NotNull @Size(min = 6) @MaxUtf8Bytes(72) String newPassword)`; `MessageResponse(String message)`.

- [ ] **Step 1: Write the failing tests**
  - Web slice: known, unknown and cooling-down emails all give 202 and the identical neutral body; malformed email → 400 `Dữ liệu không hợp lệ`; `TooManyRequestsException` → 429 + `Retry-After` + the per-IP message; `ServiceUnavailableException` → 503; reset 204; `InvalidResetTokenException` → 400 with the invalid-link message; 5-char and 73-byte (multi-byte Vietnamese) passwords → 400.
  - `SecurityRulesTest`: both endpoints reachable without a token; a reset token used as bearer on `/portal/me` → 401.
  - `PasswordResetFlowIT` (MySQL + Redis containers, `@MockitoBean MailSender`, `verify(mailSender, timeout(5000)).send(captor)`): request → link in captured mail → reset → `/portal/login` with the new password 200 and old password 401; reuse of the link → 400; two links requested 61 s apart (mutable clock), newer used → older → 400; an access token and a refresh cookie from before the reset → 401; INACTIVE + `email_verified=0` user is ACTIVE after reset and can sign in; INACTIVE + `email_verified=1` stays INACTIVE (login 403); lockout keys of the user are gone after reset; audit rows `PASSWORD_RESET_REQUESTED`, `PASSWORD_RESET`.
  - `TimingParityIT`: median of 30 forgot requests for a known vs an unknown email differs by < 50 ms (fresh email per request to avoid the cooldown; raise the IP limit through a test property).
  - `LogHygieneTest`: run a request + reset and assert no log line contains the token or `reset-password#`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** the controller (`@RequestMapping("/portal")`, client IP from `request.getRemoteAddr()` as in `UserAuthController`) and the two exception handlers.
- [ ] **Step 4: Run these tests and the full backend suite `./mvnw -q verify`, expect PASS.**
- [ ] **Step 5: Commit** `feat(user-reset): forgot and reset password endpoints`

### Task 8: Frontend API calls

**Files:**
- Create: `UP/src/utils/passwordReset.ts`
- Modify: `UP/src/utils/api.ts` (`AUTH_ENDPOINTS` gains `/portal/forgot-password`, `/portal/reset-password`)
- Test: `UP/tests/utils/passwordReset.spec.ts`

**Interfaces:**
- Produces: `requestPasswordReset(email: string): Promise<void>`; `resetPassword(token: string, newPassword: string): Promise<void>`; `class PasswordResetError extends Error { kind: 'invalid-link' | 'rate-limited' | 'unavailable' | 'bad-request'; retryAfterSeconds?: number }`; `RESET_MESSAGES` with keys `sent`, `invalidLink`, `rateLimited`, `unavailable`, `badRequest`, `success` (Vietnamese; `sent` and `invalidLink` equal the backend strings, `success` = `Đặt lại mật khẩu thành công. Vui lòng đăng nhập bằng mật khẩu mới.`).

- [ ] **Step 1: Write the failing tests** with `installFetchMock`: correct method, path and body; 202 resolves; 400 on reset → `invalid-link`, 400 on forgot → `bad-request`, 429 → `rate-limited` with `Retry-After`, 503/network → `unavailable`; a 401 never triggers `/portal/refresh`.
- [ ] **Step 2: Run `pnpm vitest run tests/utils/passwordReset.spec.ts`, expect FAIL.**
- [ ] **Step 3: Implement** via `apiFetch`.
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(user-reset): portal API calls for password reset`

### Task 9: Forgot-password page

**Files:**
- Create: `UP/src/pages/forgot-password.vue` (from `reference/vuexy-full/src/pages/forgot-password.vue`)
- Modify: `UP/src/plugins/1.router/guards.ts` (send a signed-in user away from `/forgot-password` as from `/login`)
- Test: `UP/tests/pages/forgot-password.spec.ts`, `UP/tests/plugins/guards.spec.ts`

**Interfaces:** Consumes Task 8. Page meta `{ layout: 'blank', public: true }`.

- [ ] **Step 1: Write the failing tests:** Vietnamese texts (title `Quên mật khẩu? 🔒`, field `Email`, button `Gửi liên kết đặt lại`, link `Quay lại đăng nhập` → `/login`), no English Vuexy text; empty or malformed email → field error, no request; submit → neutral `RESET_MESSAGES.sent` alert and button disabled for 60 s (fake timers), one request per click; 429 → rate-limited alert; 503 → unavailable alert; guard: signed-in user on `/forgot-password` → `/`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** the page (auth-v2 layout, `auth-v2-forgot-password-illustration-*`) and the guard change.
- [ ] **Step 4: Run the page and guard specs, expect PASS.**
- [ ] **Step 5: Commit** `feat(user-reset): forgot-password page`

### Task 10: Reset-password page

**Files:**
- Create: `UP/src/pages/reset-password.vue` (from `reference/vuexy-full/src/pages/pages/authentication/reset-password-v2.vue`)
- Test: `UP/tests/pages/reset-password.spec.ts`

**Interfaces:** Consumes Task 8 and `useAuthStore().clearSession()`. Page meta `{ layout: 'blank', public: true }`.

- [ ] **Step 1: Write the failing tests:**
  - Opened as `/reset-password#token=abc`: token read, `history.replaceState` called so the URL no longer contains `abc`.
  - Opened without a token: invalid-link alert with a link to `/forgot-password`, form hidden, no request.
  - Validation: new password < 6 chars, confirmation mismatch → field errors, no request.
  - Success → store session cleared (a signed-in user in the store becomes anonymous) and navigation to `/login?reset=1`.
  - 400 → invalid-link alert with link to `/forgot-password`; 503 → unavailable alert; submit disabled while pending.
  - Vietnamese texts: `Đặt lại mật khẩu 🔒`, `Mật khẩu mới`, `Xác nhận mật khẩu`, `Đặt mật khẩu mới`, `Quay lại đăng nhập`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** (`auth-v2-reset-password-illustration-*`).
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(user-reset): reset-password page`

### Task 11: Login page link, success notice, docs and manual check

**Files:**
- Modify: `UP/src/pages/login.vue`, `UP/README.md`, `services/user-management/README.md`
- Test: `UP/tests/pages/login.spec.ts`

- [ ] **Step 1: Write the failing tests:** a `Quên mật khẩu?` link to `/forgot-password` under the password field (Vuexy position); `/login?reset=1` shows `RESET_MESSAGES.success` as a success alert; the existing "no English Vuexy text" test still passes.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement**; document the flow and env vars in both READMEs.
- [ ] **Step 4: Run the full frontend checks `pnpm test && pnpm lint && pnpm typecheck` and backend `./mvnw -q verify`, expect all PASS.**
- [ ] **Step 5: Manual check (real Mailgun):** with real `MAILGUN_*` and `PORTAL_URL` in `.env`, request a reset for a test user whose email you own; the mail arrives, the link opens the page, the new password signs in, the old one does not. Record the result in `services/user-management/README.md` under "Manual checks".
- [ ] **Step 6: Commit** `feat(user-reset): login link and docs`
