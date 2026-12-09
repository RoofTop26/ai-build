import { FetchError, ofetch } from 'ofetch'
import type { FetchOptions } from 'ofetch'
import { useAuthStore } from '@/stores/auth'
import type { AuthResponse } from '@/stores/auth'

/** Endpoints that must never trigger a refresh-and-retry on 401. */
const AUTH_ENDPOINTS = ['/portal/login', '/portal/refresh', '/portal/logout', '/portal/forgot-password', '/portal/reset-password']

function baseURL(): string {
  return import.meta.env.VITE_API_BASE_URL || ''
}

let forbiddenHandler: (() => void) | null = null

/** Called after a 403 has cleared the session (the router registers a redirect to /login). */
export function setForbiddenHandler(handler: (() => void) | null) {
  forbiddenHandler = handler
}

let sessionEndedHandler: (() => void) | null = null

/** Called when an existing session could not be renewed (the router sends the user to /login?expired=1). */
export function setSessionEndedHandler(handler: (() => void) | null) {
  sessionEndedHandler = handler
}

/** Delay before the single retry of a failed renewal (research R8: another tab may have just rotated the cookie). */
export const REFRESH_RETRY_DELAY_MS = 500

let inFlightRefresh: Promise<boolean> | null = null

/**
 * Renews the session using the HttpOnly refresh cookie. Concurrent callers share one request.
 * Resolves true when a new access token was stored, false when the session is over (state cleared).
 * When a session existed, a failure is retried once after REFRESH_RETRY_DELAY_MS; if that fails too the
 * session-ended handler is notified.
 */
export function refreshSession(): Promise<boolean> {
  if (!inFlightRefresh) {
    inFlightRefresh = doRefresh().finally(() => {
      inFlightRefresh = null
    })
  }

  return inFlightRefresh
}

async function requestRefresh(): Promise<AuthResponse | null> {
  try {
    return await ofetch<AuthResponse>('/portal/refresh', {
      baseURL: baseURL(),
      method: 'POST',
      credentials: 'include',
      headers: { 'X-Requested-With': 'user-portal' },
    })
  }
  catch {
    return null
  }
}

async function doRefresh(): Promise<boolean> {
  const store = useAuthStore()
  const hadSession = store.accessToken !== null

  store.markRefreshing()

  let response = await requestRefresh()

  if (!response && hadSession) {
    await new Promise(resolve => setTimeout(resolve, REFRESH_RETRY_DELAY_MS))
    response = await requestRefresh()
  }

  if (response) {
    store.setSession(response)

    return true
  }

  store.clearSession()
  if (hadSession)
    sessionEndedHandler?.()

  return false
}

function isAuthEndpoint(url: string) {
  return AUTH_ENDPOINTS.some(path => url.startsWith(path))
}

/**
 * Typed API client: base URL from VITE_API_BASE_URL, cookies sent (credentials: 'include'),
 * bearer token from the auth store, and on 401 a single shared refresh followed by one retry.
 * A 403 clears the session and calls the forbidden handler, except on auth endpoints: there a 403 is a sign-in
 * answer (e.g. account not activated, 002 research U3), not a lost session.
 */
export async function apiFetch<T>(url: string, options: FetchOptions<'json'> = {}): Promise<T> {
  const store = useAuthStore()

  const send = () => {
    const headers = new Headers(options.headers as HeadersInit | undefined)

    if (store.accessToken)
      headers.set('Authorization', `Bearer ${store.accessToken}`)

    return ofetch<T>(url, { ...options, baseURL: baseURL(), credentials: 'include', headers })
  }

  try {
    return await send()
  }
  catch (error) {
    if (error instanceof FetchError && error.status === 401 && !isAuthEndpoint(url) && await refreshSession())
      return await send()
    if (error instanceof FetchError && error.status === 403 && !isAuthEndpoint(url)) {
      store.clearSession()
      forbiddenHandler?.()
    }

    throw error
  }
}
