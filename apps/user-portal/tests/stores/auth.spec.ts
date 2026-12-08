import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authResponse, header, installFetchMock, json } from '../support/fetchMock'
import { LoginError, useAuthStore } from '@/stores/auth'

let mock: ReturnType<typeof installFetchMock>

beforeEach(() => {
  setActivePinia(createPinia())
  mock = installFetchMock()
})

afterEach(() => {
  vi.unstubAllGlobals()
})

async function loginError(promise: Promise<unknown>): Promise<LoginError> {
  try {
    await promise
  }
  catch (e) {
    if (e instanceof LoginError)
      return e
    throw e
  }
  throw new Error('expected LoginError')
}

describe('auth store login()', () => {
  it('posts the credentials and stores the session', async () => {
    mock.setHandler(() => json(200, authResponse('tok', 'alice')))

    const store = useAuthStore()

    await store.login('alice', 'secret')

    const call = mock.calls[0]

    expect(call.url).toMatch(/\/portal\/login$/)
    expect(call.init.method).toBe('POST')
    expect(call.init.credentials).toBe('include')
    expect(JSON.parse(String(call.init.body))).toEqual({ username: 'alice', password: 'secret' })
    expect(header(call.init, 'Authorization')).toBeNull()
    expect(store.status).toBe('authenticated')
    expect(store.accessToken).toBe('tok')
    expect(store.user?.username).toBe('alice')
    expect(store.user?.role).toBe('USER')
  })

  it('maps 401 to the generic Vietnamese credentials message', async () => {
    mock.setHandler(() => json(401, { error: 'whatever the server says' }))

    const error = await loginError(useAuthStore().login('alice', 'bad'))

    expect(error.kind).toBe('invalid')
    expect(error.message).toBe('Tên đăng nhập hoặc mật khẩu không đúng')
    expect(useAuthStore().status).toBe('anonymous')
  })

  it('maps 429 to a lock message with the retry delay', async () => {
    mock.setHandler(() => json(429, { error: 'x' }, { 'Retry-After': '600' }))

    const error = await loginError(useAuthStore().login('alice', 'bad'))

    expect(error.kind).toBe('locked')
    expect(error.retryAfterSeconds).toBe(600)
    expect(error.message).toContain('10 phút')
  })

  it.each([500, 503])('maps %i to a distinct try-again-later message', async status => {
    mock.setHandler(() => json(status, { error: 'x' }))

    const error = await loginError(useAuthStore().login('alice', 'secret'))

    expect(error.kind).toBe('unavailable')
    expect(error.message).toBe('Hệ thống đang bận, vui lòng thử lại sau')
  })

  it('maps a network failure to the try-again-later message', async () => {
    mock.setHandler(() => Promise.reject(new TypeError('Failed to fetch')))

    const error = await loginError(useAuthStore().login('alice', 'secret'))

    expect(error.kind).toBe('unavailable')
  })

  it('maps 400 to an invalid-input message', async () => {
    mock.setHandler(() => json(400, { error: 'x' }))

    const error = await loginError(useAuthStore().login('alice', 'secret'))

    expect(error.kind).toBe('bad-request')
    expect(error.message).toBe('Dữ liệu không hợp lệ')
  })

  it('maps 403 to the account-not-activated message (002, correct password only)', async () => {
    mock.setHandler(() => json(403, { error: 'Tài khoản chưa được kích hoạt' }))

    const error = await loginError(useAuthStore().login('pending', 'secret'))

    expect(error.kind).toBe('inactive')
    expect(error.message).toBe('Tài khoản chưa được kích hoạt')
    expect(useAuthStore().status).toBe('anonymous')
    expect(useAuthStore().accessToken).toBeNull()
  })
})
