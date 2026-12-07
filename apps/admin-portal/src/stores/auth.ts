import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

/** contracts/admin-auth.openapi.yaml AdminProfile */
export interface AdminProfile {
  id: number
  username: string
  role: 'ADMIN'
}

/** contracts/admin-auth.openapi.yaml AuthResponse */
export interface AuthResponse {
  accessToken: string
  expiresIn: number
  admin: AdminProfile
}

export type AuthStatus = 'anonymous' | 'refreshing' | 'authenticated'

/**
 * Auth state. The access token lives in memory only (never localStorage/cookies);
 * the refresh token is an HttpOnly cookie the browser handles.
 */
export const useAuthStore = defineStore('auth', () => {
  const user = ref<AdminProfile | null>(null)
  const accessToken = ref<string | null>(null)
  const status = ref<AuthStatus>('anonymous')
  const expiresAt = ref<number | null>(null)

  const isAuthenticated = computed(() => status.value === 'authenticated' && accessToken.value !== null)
  const isAdmin = computed(() => user.value?.role === 'ADMIN')

  function setSession(response: AuthResponse) {
    user.value = response.admin
    accessToken.value = response.accessToken
    expiresAt.value = Date.now() + response.expiresIn * 1000
    status.value = 'authenticated'
  }

  function clearSession() {
    user.value = null
    accessToken.value = null
    expiresAt.value = null
    status.value = 'anonymous'
  }

  function markRefreshing() {
    status.value = 'refreshing'
  }

  return { user, accessToken, status, expiresAt, isAuthenticated, isAdmin, setSession, clearSession, markRefreshing }
})
