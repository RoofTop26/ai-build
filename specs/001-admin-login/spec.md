# Feature Specification: Admin Portal Login

**Feature Branch**: `001-admin-login`

**Created**: 2026-12-07

**Status**: Draft

**Input**: User description: "Tính năng đăng nhập cho admin portal. Admin nhập email + mật khẩu để đăng nhập; sai thông tin thì báo lỗi chung; đăng nhập sai nhiều lần thì bị tạm khoá; đăng nhập thành công vào dashboard, giữ phiên, tự gia hạn khi gần hết hạn; có nút đăng xuất và phiên cũ không dùng được nữa; chưa đăng nhập hoặc không phải admin thì không vào được trang admin; giao diện dựa trên trang login của Vuexy."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Sign in with username and password (Priority: P1)

An administrator opens the admin portal, enters their username and password on the login page, and lands on the dashboard. If the credentials are wrong, they see one generic error message that does not reveal whether the username or the password was incorrect.

**Why this priority**: Without sign-in, no other admin feature is reachable. This alone is a viable MVP.

**Independent Test**: Submit valid admin credentials and confirm arrival at the dashboard; submit a wrong username and a wrong password separately and confirm the identical error message is shown in both cases.

**Acceptance Scenarios**:

1. **Given** an active admin account, **When** the admin submits the correct username and password, **Then** they are taken to the dashboard.
2. **Given** the login page, **When** the admin submits an unknown username, **Then** a generic "username or password is incorrect" message is shown and no session is created.
3. **Given** the login page, **When** the admin submits a known username with a wrong password, **Then** the exact same generic message is shown.
4. **Given** the login page, **When** the username is empty or the password is empty, **Then** the form shows field-level validation and does not submit.

---

### User Story 2 - Temporary lockout after repeated failures (Priority: P2)

After several consecutive failed sign-in attempts, further attempts are temporarily blocked and the user is told to try again later, protecting accounts from password guessing.

**Why this priority**: Core security protection, but only meaningful once sign-in exists.

**Independent Test**: Make the maximum number of failed attempts, then try the correct password and confirm sign-in is refused until the lock period ends.

**Acceptance Scenarios**:

1. **Given** an account with failed attempts at the limit, **When** the admin tries again (even with the correct password), **Then** sign-in is refused with a message that sign-in is temporarily locked and when to retry.
2. **Given** a locked account, **When** the lock period has elapsed, **Then** the admin can sign in normally and the failed-attempt count is reset.
3. **Given** failed attempts below the limit, **When** the admin signs in successfully, **Then** the failed-attempt count is reset.
4. **Given** an unknown username, **When** repeated attempts are made, **Then** the same lockout behavior and messages apply so account existence is not revealed.

---

### User Story 3 - Persistent session with automatic renewal (Priority: P2)

After signing in, the admin stays signed in while working. The session is renewed automatically shortly before it expires, so an active admin is not interrupted. If the session cannot be renewed (expired or revoked), the admin is returned to the login page.

**Why this priority**: Prevents repeated logins during normal work; secondary to being able to sign in at all.

**Independent Test**: Sign in, keep using the portal past the original session lifetime, and confirm no re-login is required; then leave the portal idle beyond the maximum session lifetime and confirm re-login is required.

**Acceptance Scenarios**:

1. **Given** a signed-in admin nearing session expiry, **When** they continue using the portal, **Then** the session is renewed without interruption or data loss.
2. **Given** a signed-in admin reloads or reopens the portal within the session lifetime, **When** the page loads, **Then** they remain signed in.
3. **Given** a session that has expired or can no longer be renewed, **When** the admin acts, **Then** they are redirected to the login page with a notice that the session ended.

---

### User Story 4 - Sign out and session invalidation (Priority: P2)

The admin clicks a sign-out button. They return to the login page, and the previous session can no longer be used anywhere, including by copies of its credentials.

**Why this priority**: Needed for shared machines and security, but depends on sign-in.

**Independent Test**: Sign in, capture the session credentials, sign out, then replay the old credentials and confirm they are rejected.

**Acceptance Scenarios**:

1. **Given** a signed-in admin, **When** they click sign out, **Then** they are taken to the login page and local session data is cleared.
2. **Given** a signed-out session, **When** its old credentials are used for any admin request or renewal, **Then** the request is rejected.
3. **Given** the admin is signed in on two devices, **When** they sign out on one, **Then** the other device's session is unaffected.

---

### User Story 5 - Admin-only access to protected pages (Priority: P1)

Anyone who is not signed in, or who is signed in with a non-admin account, cannot open admin pages or obtain admin data.

**Why this priority**: Fundamental access control; the login is meaningless without enforcement.

**Independent Test**: Open an admin page URL while signed out and while signed in as a non-admin; confirm access is denied in both cases.

**Acceptance Scenarios**:

1. **Given** a signed-out visitor, **When** they open any admin page URL directly, **Then** they are redirected to the login page, and after signing in they return to the page they requested.
2. **Given** a signed-in non-admin user, **When** they try to use the admin login or admin pages, **Then** access is denied.
3. **Given** a signed-in admin, **When** they open the login page, **Then** they are redirected to the dashboard.
4. **Given** a signed-out client, **When** it requests admin data directly, **Then** the request is refused.

---

### Edge Cases

- Double-click or repeated submit on the login button: handled by FR-002 (UI only; the server counts every request it receives).
- A deactivated admin account is treated like invalid credentials with the same generic message.
- Network or server failure during sign-in shows a distinct "try again later" error, not the credentials error.
- Several browser tabs open: sign-out in one tab ends the session everywhere; other tabs are returned to the login page the next time they call the server or renew the session.
- Renewal fails because the server is unreachable: the admin sees a notice and is not silently kept in a stale state.
- Username comparison ignores letter case and surrounding spaces.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST let an admin sign in with a username and password through a dedicated login page.
- **FR-002**: The system MUST validate that the username and the password are not empty before submission, and MUST block repeated submits while a sign-in request is pending.
- **FR-003**: On any failed sign-in (unknown username, wrong password, deactivated account), the system MUST show the same generic error message and MUST NOT reveal which part was wrong.
- **FR-004**: The system MUST count consecutive failed sign-in attempts per account identifier and temporarily lock sign-in once the limit is reached.
- **FR-005**: While locked, the system MUST refuse sign-in even with correct credentials and MUST tell the user to retry later; the lock MUST end automatically after the lock period.
- **FR-006**: The system MUST apply lockout behavior and messages identically to unknown usernames so account existence is not disclosed.
- **FR-007**: A successful sign-in MUST reset the failed-attempt count and take the admin to the dashboard.
- **FR-008**: The system MUST keep the admin signed in across page reloads for the duration of the session.
- **FR-009**: The system MUST automatically renew the session shortly before it expires while the admin is actively using the portal.
- **FR-010**: When a session cannot be renewed, the system MUST return the admin to the login page with a session-ended notice.
- **FR-011**: The system MUST provide a visible sign-out control on all admin pages.
- **FR-012**: On sign-out, the system MUST invalidate the session server-side so its credentials can no longer access admin data or be renewed, and MUST clear local session data.
- **FR-013**: The system MUST deny access to all admin pages and admin data for unauthenticated visitors and for authenticated users without the admin role.
- **FR-014**: Unauthenticated visitors opening an admin page MUST be redirected to login and, after successful sign-in, returned to the requested page.
- **FR-015**: The login page MUST follow the Vuexy login page design and be responsive.
- **FR-016**: The system MUST record sign-in successes, failures, lockouts and sign-outs for security auditing, without storing passwords.
- **FR-017**: All user-facing messages and labels on the login flow MUST be in Vietnamese and MUST NOT expose technical details.

### Key Entities *(include if feature involves data)*

- **Admin Account**: A person authorized to use the admin portal; has a username, a credential and an active/deactivated status. Every account in the admin accounts store has the admin role.
- **Session**: A period of authenticated access for one admin on one device; has a start, an expiry, can be renewed, and can be ended (signed out/revoked).
- **Failed Attempt Record**: Count of consecutive failed sign-ins for an account identifier and the time until which sign-in is locked.
- **Security Audit Event**: A record of a sign-in outcome, lockout, renewal failure or sign-out, with time and account identifier.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An admin with valid credentials reaches the dashboard in under 10 seconds from opening the login page.
- **SC-002**: In testing, 100% of failed sign-ins (unknown username, wrong password, deactivated account) show an identical message and comparable response time, so none can be distinguished by a user.
- **SC-003**: After the allowed number of failed attempts, 100% of further attempts are refused until the lock period ends.
- **SC-004**: An actively working admin experiences zero forced re-logins during a full working day (8 hours) due to session expiry.
- **SC-005**: 100% of requests using credentials of a signed-out session are rejected.
- **SC-006**: 100% of attempts to open admin pages or admin data while signed out or as a non-admin are denied.
- **SC-007**: 90% of admins complete sign-in successfully on their first attempt without assistance.

## Assumptions

- Admins sign in with a **username** (not an email); the existing admin accounts of the legacy system are reused as-is (username + password hash), plus an active flag.
- Admin accounts already exist (created outside this feature); account creation, password reset and email verification are out of scope. In development only, the first admin is created automatically on startup (see plan).
- The portal is internal; deliberate lockout of a known username by repeated wrong attempts is an accepted risk (no IP-based limit or early unlock in this version).
- The interface language is Vietnamese.
- App cũ phải tắt khi dùng service mới (vì POST /admin/admins công khai). The legacy app is not in production and never runs alongside the new service on the shared database.
- Passwords are limited to 72 bytes (BCrypt limit); longer input is rejected by validation, not by a server error.
- The admin portal and the API are served from the same site (same registrable domain), so the refresh cookie can be sent.
- SC-001 is verified by a manual timed check; SC-004 by a simulated-clock test.
- Lockout default: 5 consecutive failed attempts lock sign-in for 15 minutes.
- Session default: short-lived access with automatic renewal while active, and a maximum total session lifetime of 24 hours without re-entering credentials; exact durations are tunable in planning.
- Sign-out ends only the current device's session.
- No multi-factor authentication, "remember me", or social login in this version.
- Only the admin portal is covered; the user portal login is a separate feature.
- Authentication backend is the user-management service defined in the project constitution.
