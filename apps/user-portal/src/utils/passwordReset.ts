import { FetchError } from 'ofetch'
import { apiFetch } from '@/utils/api'

export type PasswordResetErrorKind = 'invalid-link' | 'rate-limited' | 'unavailable' | 'bad-request'

export const RESET_MESSAGES = {
  sent: 'Nếu email đã được đăng ký, bạn sẽ nhận được hướng dẫn đặt lại mật khẩu.',
  invalidLink: 'Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn',
  rateLimited: 'Bạn đã gửi quá nhiều yêu cầu. Vui lòng thử lại sau.',
  unavailable: 'Hệ thống đang bận, vui lòng thử lại sau',
  badRequest: 'Dữ liệu không hợp lệ',
  success: 'Đặt lại mật khẩu thành công. Vui lòng đăng nhập bằng mật khẩu mới.',
} as const

/** Forgot/reset-password failure with a Vietnamese, user-facing message. */
export class PasswordResetError extends Error {
  constructor(readonly kind: PasswordResetErrorKind, message: string, readonly retryAfterSeconds?: number) {
    super(message)
    this.name = 'PasswordResetError'
  }
}

function toPasswordResetError(error: unknown): PasswordResetError {
  if (!(error instanceof FetchError) || !error.status)
    return new PasswordResetError('unavailable', RESET_MESSAGES.unavailable)
  if (error.status === 400) {
    // The backend answers 400 for any token problem and for validation errors; only the former is an invalid link.
    if (error.data?.error === RESET_MESSAGES.invalidLink)
      return new PasswordResetError('invalid-link', RESET_MESSAGES.invalidLink)

    return new PasswordResetError('bad-request', RESET_MESSAGES.badRequest)
  }
  if (error.status === 429) {
    const seconds = Number(error.response?.headers.get('Retry-After')) || undefined

    return new PasswordResetError('rate-limited', RESET_MESSAGES.rateLimited, seconds)
  }

  return new PasswordResetError('unavailable', RESET_MESSAGES.unavailable)
}

/** POST /portal/forgot-password; resolves on the neutral 202, throws PasswordResetError otherwise. */
export async function requestPasswordReset(email: string): Promise<void> {
  try {
    await apiFetch('/portal/forgot-password', { method: 'POST', body: { email } })
  }
  catch (error) {
    throw toPasswordResetError(error)
  }
}

/** POST /portal/reset-password; resolves on 204, throws PasswordResetError otherwise. */
export async function resetPassword(token: string, newPassword: string): Promise<void> {
  try {
    await apiFetch('/portal/reset-password', { method: 'POST', body: { token, newPassword } })
  }
  catch (error) {
    throw toPasswordResetError(error)
  }
}
