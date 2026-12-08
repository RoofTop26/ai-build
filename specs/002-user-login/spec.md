# Feature Specification: User Portal Login

**Feature Branch**: `002-user-login`

**Created**: 2026-12-07

**Status**: Draft

**Input**: User description: "Tính năng đăng nhập cho user portal (apps/user-portal), dùng bảng users có sẵn (đăng nhập bằng username như code cũ, user INACTIVE thì không được đăng nhập). Hành vi giống 001-admin-login: lỗi chung, khoá khi sai nhiều lần, giữ phiên và tự gia hạn, đăng xuất. Tái sử dụng tối đa code của 001. Giao diện lấy từ trang login của reference/vuexy-full."

## Clarifications

### Session 2026-12-08

- Q: Which message does an inactive account see after submitting the correct username and password? → A: A specific "account not activated" message, shown only after the password has been verified (as in the legacy system); a wrong password always gets the generic credentials error.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Sign in with username and password (Priority: P1)

A customer opens the user portal, enters their username and password on the login page, and lands on the portal home page. If the credentials are wrong, they see one generic error message that does not reveal whether the username or the password was incorrect.

**Why this priority**: Without sign-in, no personal feature of the user portal is reachable. This alone is a viable MVP.

**Independent Test**: Submit valid credentials of an active user and confirm arrival at the home page; submit a wrong username and a wrong password separately and confirm the identical error message is shown in both cases.

**Acceptance Scenarios**:

1. **Given** an active user account, **When** the user submits the correct username and password, **Then** they are taken to the portal home page.
2. **Given** the login page, **When** the user submits an unknown username, **Then** a generic "username or password is incorrect" message is shown and no session is created.
3. **Given** the login page, **When** the user submits a known username with a wrong password, **Then** the exact same generic message is shown.
4. **Given** the login page, **When** the username is empty or the password is empty, **Then** the form shows field-level validation and does not submit.
5. **Given** an inactive user account, **When** the user submits the correct username and password, **Then** no session is created and a specific "account not activated" message is shown (only after the password has been verified, so the status is never revealed to someone without the correct password).
6. **Given** an inactive user account, **When** a wrong password is submitted, **Then** the generic credentials error is shown (inactive status is never revealed without the correct password).

---

### User Story 2 - Temporary lockout after repeated failures (Priority: P2)

After several consecutive failed sign-in attempts, further attempts are temporarily blocked and the user is told to try again later, protecting accounts from password guessing.

**Why this priority**: Core security protection, but only meaningful once sign-in exists.

**Independent Test**: Make the maximum number of failed attempts, then try the correct password and confirm sign-in is refused until the lock period ends.

**Acceptance Scenarios**:

1. **Given** an account with failed attempts at the limit, **When** the user tries again (even with the correct password), **Then** sign-in is refused with a message that sign-in is temporarily locked and when to retry.
2. **Given** a locked account, **When** the lock period has elapsed, **Then** the user can sign in normally and the failed-attempt count is reset.
3. **Given** failed attempts below the limit, **When** the user signs in successfully, **Then** the failed-attempt count is reset.
4. **Given** an unknown username, **When** repeated attempts are made, **Then** the same lockout behavior and messages apply so account existence is not revealed.
5. **Given** a username that exists both as an administrator and as a portal user, **When** the user portal sign-in is locked for that username, **Then** admin portal sign-in for the same username is unaffected, and vice versa.

---

### User Story 3 - Persistent session with automatic renewal (Priority: P2)

After signing in, the user stays signed in while using the portal. The session is renewed automatically shortly before it expires, so an active user is not interrupted. If the session cannot be renewed (expired, revoked, or the account was deactivated), the user is returned to the login page.

**Why this priority**: Prevents repeated logins during normal use; secondary to being able to sign in at all.

**Independent Test**: Sign in, keep using the portal past the original session lifetime, and confirm no re-login is required; then leave the portal idle beyond the maximum session lifetime and confirm re-login is required.

**Acceptance Scenarios**:

1. **Given** a signed-in user nearing session expiry, **When** they continue using the portal, **Then** the session is renewed without interruption or data loss.
2. **Given** a signed-in user reloads or reopens the portal within the session lifetime, **When** the page loads, **Then** they remain signed in.
3. **Given** a session that has expired or can no longer be renewed, **When** the user acts, **Then** they are redirected to the login page with a notice that the session ended.
4. **Given** a signed-in user whose account has since become inactive, **When** the session is due for renewal, **Then** renewal is refused and the user is returned to the login page.

---

### User Story 4 - Sign out and session invalidation (Priority: P2)

The user clicks a sign-out button. They return to the login page, and the previous session can no longer be used anywhere, including by copies of its credentials.

**Why this priority**: Needed for shared devices and security, but depends on sign-in.

**Independent Test**: Sign in, capture the session credentials, sign out, then replay the old credentials and confirm they are rejected.

**Acceptance Scenarios**:

1. **Given** a signed-in user, **When** they click sign out, **Then** they are taken to the login page and local session data is cleared.
2. **Given** a signed-out session, **When** its old credentials are used for any user request or renewal, **Then** the request is rejected.
3. **Given** the user is signed in on two devices, **When** they sign out on one, **Then** the other device's session is unaffected.

---

### User Story 5 - User-only access to protected pages (Priority: P1)

Anyone who is not signed in to the user portal cannot open its protected pages or obtain personal user data. A user portal session cannot be used for administrator functions, and an administrator session cannot be used for user portal functions.

**Why this priority**: Fundamental access control; the login is meaningless without enforcement.

**Independent Test**: Open a protected user portal URL while signed out and with an admin session; confirm access is denied in both cases. Use a user session against an admin function and confirm it is denied.

**Acceptance Scenarios**:

1. **Given** a signed-out visitor, **When** they open a protected user portal page URL directly, **Then** they are redirected to the login page, and after signing in they return to the page they requested.
2. **Given** a signed-in user, **When** they open the login page, **Then** they are redirected to the home page.
3. **Given** a signed-out client, **When** it requests personal user data directly, **Then** the request is refused.
4. **Given** a valid user portal session, **When** it is used to request administrator data, **Then** the request is refused.
5. **Given** a valid administrator session, **When** it is used to request user portal data, **Then** the request is refused.

---

### Edge Cases

- Double-click or repeated submit on the login button: handled by FR-002 (UI only; the server counts every request it receives).
- Network or server failure during sign-in shows a distinct "try again later" error, not the credentials error.
- Several browser tabs open: sign-out in one tab ends the session everywhere; other tabs are returned to the login page the next time they call the server or renew the session.
- Renewal fails because the server is unreachable: the user sees a notice and is not silently kept in a stale state.
- Username comparison ignores letter case and surrounding spaces.
- The same browser is signed in to both the admin portal and the user portal: the two sessions are independent; signing out of one does not end the other.
- Users who registered in the legacy system but never verified their email are inactive and cannot sign in.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST let a portal user sign in with a username and password through a dedicated user portal login page, using the existing user accounts.
- **FR-002**: The system MUST validate that the username and the password are not empty before submission, and MUST block repeated submits while a sign-in request is pending.
- **FR-003**: On any failed sign-in caused by an unknown username or a wrong password, the system MUST show the same generic error message and MUST NOT reveal which part was wrong.
- **FR-004**: The system MUST refuse sign-in for inactive user accounts and MUST NOT create a session for them; when the correct password is supplied, a specific "account not activated" message is shown; otherwise the generic credentials error is shown.
- **FR-005**: The system MUST count consecutive failed sign-in attempts per account identifier and temporarily lock sign-in once the limit is reached. User portal and admin portal counts MUST be kept separate.
- **FR-006**: While locked, the system MUST refuse sign-in even with correct credentials and MUST tell the user to retry later; the lock MUST end automatically after the lock period.
- **FR-007**: The system MUST apply lockout behavior and messages identically to unknown usernames so account existence is not disclosed.
- **FR-008**: A successful sign-in MUST reset the failed-attempt count and take the user to the home page (or to the protected page they originally requested).
- **FR-009**: The system MUST keep the user signed in across page reloads for the duration of the session.
- **FR-010**: The system MUST automatically renew the session shortly before it expires while the user is actively using the portal; renewal MUST be refused if the account is no longer active.
- **FR-011**: When a session cannot be renewed, the system MUST return the user to the login page with a session-ended notice.
- **FR-012**: The system MUST provide a visible sign-out control on all protected user portal pages.
- **FR-013**: On sign-out, the system MUST invalidate the session server-side so its credentials can no longer access user data or be renewed, and MUST clear local session data.
- **FR-014**: The system MUST deny access to protected user portal pages and personal user data for unauthenticated visitors and for sessions that are not user portal sessions; user portal sessions MUST be denied access to administrator functions.
- **FR-015**: Unauthenticated visitors opening a protected page MUST be redirected to login and, after successful sign-in, returned to the requested page.
- **FR-016**: The login page MUST follow the Vuexy login page design (the same variant used by the admin portal login) and be responsive.
- **FR-017**: The system MUST record sign-in successes, failures, lockouts, renewal failures and sign-outs of portal users for security auditing, distinguishable from admin events, without storing passwords.
- **FR-018**: All user-facing messages and labels on the login flow MUST be in Vietnamese and MUST NOT expose technical details.
- **FR-019**: The sign-in behavior (messages, lockout, session lifetime, renewal, sign-out) MUST match the admin portal login (feature 001) except where this specification states otherwise.

### Key Entities *(include if feature involves data)*

- **User Account**: An existing customer account of the user portal; has a username, a credential, an email and a status (active/inactive). Only active accounts may sign in.
- **Session**: A period of authenticated access for one user on one device; has a start, an expiry, can be renewed, and can be ended (signed out/revoked). Belongs either to a user or to an administrator, never both.
- **Failed Attempt Record**: Count of consecutive failed user portal sign-ins for an account identifier and the time until which sign-in is locked; separate from admin portal records.
- **Security Audit Event**: A record of a sign-in outcome, lockout, renewal failure or sign-out, with time, account identifier and whether it concerns a user or an administrator.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A user with valid credentials reaches the home page in under 10 seconds from opening the login page.
- **SC-002**: In testing, 100% of failed sign-ins with an unknown username or wrong password show an identical message and comparable response time, so none can be distinguished by a user.
- **SC-003**: After the allowed number of failed attempts, 100% of further attempts are refused until the lock period ends.
- **SC-004**: An actively working user experiences zero forced re-logins during 8 hours of continuous use due to session expiry.
- **SC-005**: 100% of requests using credentials of a signed-out session are rejected.
- **SC-006**: 100% of attempts to open protected user portal pages or personal data while signed out or with an admin session are denied, and 100% of attempts to use a user session for admin functions are denied.
- **SC-007**: 100% of sign-in attempts by inactive accounts are refused without creating a session.
- **SC-008**: 90% of users complete sign-in successfully on their first attempt without assistance.

## Assumptions

- Users sign in with a **username** (not an email), as in the legacy system; the existing `users` accounts (username, password hash, status ACTIVE/INACTIVE) are reused as-is, with no change to existing data.
- Account creation (registration), email verification, forgot/reset password, profile and change password are out of scope; they are separate features. Inactive accounts can only be activated outside this feature.
- Lockout, session and renewal defaults are the same as feature 001: 5 consecutive failed attempts lock sign-in for 15 minutes; short-lived access with automatic renewal and a maximum total session lifetime of 24 hours without re-entering credentials.
- Lockout is per username and per portal; deliberate lockout of a known username by repeated wrong attempts is an accepted risk (no IP-based limit or early unlock in this version), as in 001.
- Sign-out ends only the current device's session.
- No multi-factor authentication, "remember me", or social login in this version; the Vuexy elements for these (remember-me checkbox, social buttons, sign-up and forgot-password links) are hidden until their features exist.
- The home page after sign-in is the existing user portal start page; the legacy profile page is not part of this feature.
- The user portal and the API are served from the same site, as for the admin portal.
- Implementation reuses the admin login (001) building blocks wherever possible rather than duplicating them; this is a delivery constraint, not a user-visible behavior.
- The interface language is Vietnamese.
- Passwords are limited to 72 bytes; longer input is rejected by validation, not by a server error.
- SC-001 and SC-008 are verified by a manual check; SC-004 by a simulated-clock test.
