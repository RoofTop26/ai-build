# admin-portal

Vue 3 + Vuetify (Vuexy) admin portal. Every page except `/login` requires a signed-in admin. The API is
`services/user-management`; see [`specs/001-admin-login/`](../../specs/001-admin-login/).

## Configuration

| Variable | Notes |
|---|---|
| `VITE_API_BASE_URL` | Base URL of `user-management`, e.g. `http://localhost:8080`. Its `ADMIN_CORS_ORIGIN` must be this portal's origin |

Put it in `.env.local` (git-ignored).

## How sign-in works

- **Access token:** kept in memory only, never in `localStorage`. It is renewed silently about 60 s before it
  expires.
- **Refresh token:** an `HttpOnly` cookie the browser sends to `/admin/refresh`. Reloading the page restores the
  session through it.
- **Failed renewal:** retried once after ~500 ms (another tab may have just rotated the cookie), then the admin is sent to
  `/login?expired=1`.
- **Lockout:** after 5 failed sign-ins the form is disabled and counts down the lock period.
- **Sign-out:** "Đăng xuất" in the user menu ends the session on the server. Other devices stay signed in.

## Run

```bash
pnpm install
pnpm dev
```

## Test

```bash
pnpm test        # Vitest (jsdom, mocked fetch)
pnpm typecheck   # vue-tsc
pnpm lint:check  # ESLint
```

CI runs all three; a red check blocks merging.
