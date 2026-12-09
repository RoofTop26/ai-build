# user-portal

Vue 3 + Vuetify (Vuexy) portal for end users. Every page except `/login` requires a signed-in user (role `USER`).
The API is `services/user-management`; see [`specs/002-user-login/`](../../specs/002-user-login/).

Files shared in spirit with `apps/admin-portal` (API client, auth store, router guard, login page) are copies, not a
shared package: change both when fixing a bug in one.

## Configuration

Put these in `.env.local` (git-ignored).

| Variable | Notes |
|---|---|
| `VITE_API_BASE_URL` | Base URL of `user-management`, e.g. `http://localhost:8080`. The service's `USER_CORS_ORIGIN` must then be this portal's origin (default `http://localhost:5174`). Leave it empty to go through the dev proxy instead |
| `VITE_DEV_API_TARGET` | Dev server only: where the `/portal` proxy forwards (default `http://localhost:8080`) |

The dev server always runs on **port 5174** (`strictPort`), next to the admin portal on 5173. It proxies `/portal/*`
to the API, so with an empty `VITE_API_BASE_URL` every call is same-origin and no CORS is involved.

## How sign-in works

- **Access token:** kept in memory only, never in `localStorage`. It is renewed silently about 60 s before it
  expires.
- **Refresh token:** an `HttpOnly` cookie (`user_refresh`, path `/portal`) the browser sends to `/portal/refresh`
  with the header `X-Requested-With: user-portal`. Reloading the page restores the session through it.
- **Failed renewal:** retried once after ~500 ms (another tab may have just rotated the cookie), then the user is
  sent to `/login?expired=1` ("Phiên đăng nhập đã kết thúc, vui lòng đăng nhập lại").
- **Inactive account:** with the correct password the page shows "Tài khoản chưa được kích hoạt"; with a wrong one
  it shows the generic error.
- **Lockout:** after 5 failed sign-ins the form is disabled and counts down the lock period. The admin portal has
  its own, separate counter.
- **Admin accounts:** cannot use this portal; a non-user session is sent back to `/login?denied=1`.
- **Sign-out:** "Đăng xuất" in the user menu ends the session on the server. Other devices and the admin portal stay
  signed in.

## Forgot / reset password

1. `/login` has a "Quên mật khẩu?" link to `/forgot-password`; the user enters their email and always sees the same
   neutral message (`POST /portal/forgot-password` answers `202` whether or not the email exists).
2. If the email is registered, Mailgun sends a link `<PORTAL_URL>/reset-password#token=...`. The token is in the URL
   fragment, so it is never sent to a server, and the page removes it from the address bar after reading it.
3. `/reset-password` takes the new password and calls `POST /portal/reset-password` (`204`). On success the user is
   sent to `/login?reset=1`, which shows a success notice.

The link is valid for 15 minutes and stops working once the password changes; a successful reset signs the user out
on every device. Rate limits (server side): 10 requests per IP per hour (`429` + `Retry-After`) and one mail per
email per 60 seconds (silent). The mail and its env vars (`MAILGUN_*`, `PORTAL_URL`) are configured in
`services/user-management`, not here.

## Run

```bash
corepack pnpm@10 install
corepack pnpm@10 dev
```

## Test

```bash
pnpm test        # Vitest (jsdom, mocked fetch)
pnpm typecheck   # vue-tsc
pnpm lint:check  # ESLint
```

CI runs all three; a red check blocks merging.
