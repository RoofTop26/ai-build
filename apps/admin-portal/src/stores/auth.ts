import { FetchError } from 'ofetch'
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { apiFetch } from '@/utils/api'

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

export type LoginErrorKind = 'invalid' | 'locked' | 'unavailable' | 'bad-request'

export const LOGIN_MESSAGES = {
  invalid: 'Tên đăng nhập hoặc mật khẩu không đúng',
  unavailable: 'Hệ thống đang bận, vui lòng thử lại sau',
  badRequest: 'Dữ liệu không hợp lệ',
  locked: (minutes: number) => `Bạn đã đăng nhập sai quá nhiều lần. Vui lòng thử lại sau ${minutes} phút`,
} as const

/** Sign-in failure with a Vietnamese, user-facing message (FR-003, FR-017). */
export class LoginError extends Error {
  constructor(readonly kind: LoginErrorKind, message: string, readonly retryAfterSeconds?: number) {
    super(message)
    this.name = 'LoginError'
  }
}

function toLoginError(error: unknown): LoginError {
  if (!(error instanceof FetchError) || !error.status)
    return new LoginError('unavailable', LOGIN_MESSAGES.unavailable)
  if (error.status === 401)
    return new LoginError('invalid', LOGIN_MESSAGES.invalid)
  if (error.status === 400)
    return new LoginError('bad-request', LOGIN_MESSAGES.badRequest)
  if (error.status === 429) {
    const seconds = Number(error.response?.headers.get('Retry-After')) || 900

    return new LoginError('locked', LOGIN_MESSAGES.locked(Math.ceil(seconds / 60)), seconds)
  }

  return new LoginError('unavailable', LOGIN_MESSAGES.unavailable)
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

  /** POST /admin/login; throws LoginError on failure. */
  async function login(username: string, password: string) {
    try {
      const response = await apiFetch<AuthResponse>('/admin/login', { method: 'POST', body: { username, password } })

      setSession(response)
    }
    catch (error) {
      clearSession()
      throw toLoginError(error)
    }
  }

  return { user, accessToken, status, expiresAt, isAuthenticated, isAdmin, setSession, clearSession, markRefreshing, login }
})
