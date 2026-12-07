import { FetchError, ofetch } from 'ofetch'
import type { FetchOptions } from 'ofetch'
import { useAuthStore } from '@/stores/auth'
import type { AuthResponse } from '@/stores/auth'

/** Endpoints that must never trigger a refresh-and-retry on 401. */
const AUTH_ENDPOINTS = ['/admin/login', '/admin/refresh']

function baseURL(): string {
  return import.meta.env.VITE_API_BASE_URL || ''
}

let forbiddenHandler: (() => void) | null = null

/** Called after a 403 has cleared the session (the router registers a redirect to /login). */
export function setForbiddenHandler(handler: (() => void) | null) {
  forbiddenHandler = handler
}

let inFlightRefresh: Promise<boolean> | null = null

/**
 * Renews the session using the HttpOnly refresh cookie. Concurrent callers share one request.
 * Resolves true when a new access token was stored, false when the session is over (state cleared).
 */
export function refreshSession(): Promise<boolean> {
  if (!inFlightRefresh) {
    inFlightRefresh = doRefresh().finally(() => {
      inFlightRefresh = null
    })
  }

  return inFlightRefresh
}

async function doRefresh(): Promise<boolean> {
  const store = useAuthStore()

  store.markRefreshing()
  try {
    const response = await ofetch<AuthResponse>('/admin/refresh', {
      baseURL: baseURL(),
      method: 'POST',
      credentials: 'include',
      headers: { 'X-Requested-With': 'admin-portal' },
    })

    store.setSession(response)

    return true
  }
  catch {
    store.clearSession()

    return false
  }
}

function isAuthEndpoint(url: string) {
  return AUTH_ENDPOINTS.some(path => url.startsWith(path))
}

/**
 * Typed API client: base URL from VITE_API_BASE_URL, cookies sent (credentials: 'include'),
 * bearer token from the auth store, and on 401 a single shared refresh followed by one retry.
 * A 403 clears the session and calls the forbidden handler.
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
    if (error instanceof FetchError && error.status === 403) {
      store.clearSession()
      forbiddenHandler?.()
    }

    throw error
  }
}
