import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { header, installFetchMock, json } from '../support/fetchMock'
import { PasswordResetError, RESET_MESSAGES, requestPasswordReset, resetPassword } from '@/utils/passwordReset'

let mock: ReturnType<typeof installFetchMock>

beforeEach(() => {
  setActivePinia(createPinia())
  vi.stubEnv('VITE_API_BASE_URL', 'http://api.test')
  mock = installFetchMock()
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.unstubAllEnvs()
})

async function failure(promise: Promise<void>): Promise<PasswordResetError> {
  try {
    await promise
  }
  catch (error) {
    expect(error).toBeInstanceOf(PasswordResetError)

    return error as PasswordResetError
  }

  throw new Error('expected a rejection')
}

describe('RESET_MESSAGES', () => {
  it('uses the exact Vietnamese texts', () => {
    expect(RESET_MESSAGES.sent).toBe('Nếu email đã được đăng ký, bạn sẽ nhận được hướng dẫn đặt lại mật khẩu.')
    expect(RESET_MESSAGES.invalidLink).toBe('Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn')
    expect(RESET_MESSAGES.rateLimited).toBe('Bạn đã gửi quá nhiều yêu cầu. Vui lòng thử lại sau.')
    expect(RESET_MESSAGES.unavailable).toBe('Hệ thống đang bận, vui lòng thử lại sau')
    expect(RESET_MESSAGES.badRequest).toBe('Dữ liệu không hợp lệ')
    expect(RESET_MESSAGES.success).toBe('Đặt lại mật khẩu thành công. Vui lòng đăng nhập bằng mật khẩu mới.')
  })
})

describe('requestPasswordReset', () => {
  it('POSTs the email to /portal/forgot-password and resolves on 202', async () => {
    mock.setHandler(() => json(202, { message: RESET_MESSAGES.sent }))

    await expect(requestPasswordReset('a@b.vn')).resolves.toBeUndefined()

    expect(mock.calls).toHaveLength(1)
    expect(mock.calls[0].url).toBe('http://api.test/portal/forgot-password')
    expect(mock.calls[0].init.method).toBe('POST')
    expect(JSON.parse(String(mock.calls[0].init.body))).toEqual({ email: 'a@b.vn' })
    expect(header(mock.calls[0].init, 'Authorization')).toBeNull()
  })

  it('maps 400 to bad-request', async () => {
    mock.setHandler(() => json(400, { error: RESET_MESSAGES.badRequest }))

    const error = await failure(requestPasswordReset('x'))

    expect(error.kind).toBe('bad-request')
    expect(error.message).toBe(RESET_MESSAGES.badRequest)
  })

  it('maps 429 to rate-limited with Retry-After', async () => {
    mock.setHandler(() => json(429, { error: RESET_MESSAGES.rateLimited }, { 'Retry-After': '120' }))

    const error = await failure(requestPasswordReset('a@b.vn'))

    expect(error.kind).toBe('rate-limited')
    expect(error.message).toBe(RESET_MESSAGES.rateLimited)
    expect(error.retryAfterSeconds).toBe(120)
  })

  it('maps 503 to unavailable', async () => {
    mock.setHandler(() => json(503, { error: 'x' }))

    expect((await failure(requestPasswordReset('a@b.vn'))).kind).toBe('unavailable')
  })

  it('maps a network failure to unavailable', async () => {
    mock.setHandler(() => {
      throw new TypeError('Failed to fetch')
    })

    const error = await failure(requestPasswordReset('a@b.vn'))

    expect(error.kind).toBe('unavailable')
    expect(error.message).toBe(RESET_MESSAGES.unavailable)
  })

  it('never calls /portal/refresh on 401', async () => {
    mock.setHandler(() => json(401, { error: 'x' }))

    await failure(requestPasswordReset('a@b.vn'))

    expect(mock.calls.some(c => c.url.endsWith('/portal/refresh'))).toBe(false)
    expect(mock.calls).toHaveLength(1)
  })
})

describe('resetPassword', () => {
  it('POSTs token and newPassword to /portal/reset-password and resolves on 204', async () => {
    mock.setHandler(() => new Response(null, { status: 204 }))

    await expect(resetPassword('tok', 'secret1')).resolves.toBeUndefined()

    expect(mock.calls[0].url).toBe('http://api.test/portal/reset-password')
    expect(mock.calls[0].init.method).toBe('POST')
    expect(JSON.parse(String(mock.calls[0].init.body))).toEqual({ token: 'tok', newPassword: 'secret1' })
  })

  it('maps 400 with the invalid-link message to invalid-link', async () => {
    mock.setHandler(() => json(400, { error: RESET_MESSAGES.invalidLink }))

    const error = await failure(resetPassword('tok', 'secret1'))

    expect(error.kind).toBe('invalid-link')
    expect(error.message).toBe(RESET_MESSAGES.invalidLink)
  })

  it('maps any other 400 to bad-request', async () => {
    mock.setHandler(() => json(400, { error: 'Dữ liệu không hợp lệ' }))

    const error = await failure(resetPassword('tok', 'a'))

    expect(error.kind).toBe('bad-request')
    expect(error.message).toBe(RESET_MESSAGES.badRequest)
  })

  it('maps 503 and network failures to unavailable', async () => {
    mock.setHandler(() => json(503, { error: 'x' }))
    expect((await failure(resetPassword('tok', 'secret1'))).kind).toBe('unavailable')

    mock.setHandler(() => {
      throw new TypeError('Failed to fetch')
    })
    expect((await failure(resetPassword('tok', 'secret1'))).kind).toBe('unavailable')
  })

  it('never calls /portal/refresh on 401', async () => {
    mock.setHandler(() => json(401, { error: 'x' }))

    await failure(resetPassword('tok', 'secret1'))

    expect(mock.calls.some(c => c.url.endsWith('/portal/refresh'))).toBe(false)
  })
})
