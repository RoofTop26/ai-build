import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { refreshSession } from '@/utils/api'

/** Renew this long before the access token expires (001 research R8). */
export const RENEW_BEFORE_EXPIRY_MS = 60_000

/** contracts/user-auth.openapi.yaml UserProfile */
export interface UserProfile {
  id: number
  username: string
  name?: string | null
  role: 'USER'
}

/** contracts/user-auth.openapi.yaml AuthResponse */
export interface AuthResponse {
  accessToken: string
  expiresIn: number
  user: UserProfile
}

export type AuthStatus = 'anonymous' | 'refreshing' | 'authenticated'

/**
 * Auth state. The access token lives in memory only (never localStorage/cookies);
 * the refresh token is an HttpOnly cookie the browser handles.
 */
export const useAuthStore = defineStore('auth', () => {
  const user = ref<UserProfile | null>(null)
  const accessToken = ref<string | null>(null)
  const status = ref<AuthStatus>('anonymous')
  const expiresAt = ref<number | null>(null)

  const isAuthenticated = computed(() => status.value === 'authenticated' && accessToken.value !== null)

  let renewTimer: ReturnType<typeof setTimeout> | undefined

  function cancelRenewal() {
    clearTimeout(renewTimer)
    renewTimer = undefined
  }

  function setSession(response: AuthResponse) {
    user.value = response.user
    accessToken.value = response.accessToken
    expiresAt.value = Date.now() + response.expiresIn * 1000
    status.value = 'authenticated'

    // Silent renewal shortly before expiry, so an active user never sees a 401.
    cancelRenewal()
    renewTimer = setTimeout(() => {
      void refreshSession()
    }, Math.max(0, response.expiresIn * 1000 - RENEW_BEFORE_EXPIRY_MS))
  }

  function clearSession() {
    cancelRenewal()
    user.value = null
    accessToken.value = null
    expiresAt.value = null
    status.value = 'anonymous'
  }

  function markRefreshing() {
    status.value = 'refreshing'
  }

  /** Restores the session after a page load from the refresh cookie; no request if one is already in memory. */
  async function init(): Promise<boolean> {
    if (isAuthenticated.value)
      return true

    return refreshSession()
  }

  return { user, accessToken, status, expiresAt, isAuthenticated, setSession, clearSession, markRefreshing, init }
})
