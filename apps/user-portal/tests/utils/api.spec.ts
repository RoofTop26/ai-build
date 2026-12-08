import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useAuthStore } from '@/stores/auth'
import { apiFetch, refreshSession } from '@/utils/api'

interface Call { url: string; init: RequestInit }

const authResponse = (token: string) => ({
  accessToken: token,
  expiresIn: 900,
  user: { id: 1, username: 'alice', name: 'Alice', role: 'USER' as const },
})

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function header(init: RequestInit, name: string) {
  return new Headers(init.headers).get(name)
}

let calls: Call[]
let handler: (url: string, init: RequestInit) => Response | Promise<Response>

beforeEach(() => {
  setActivePinia(createPinia())
  calls = []
  vi.stubEnv('VITE_API_BASE_URL', 'http://api.test')
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url
    const merged = input instanceof Request ? { method: input.method, headers: input.headers, credentials: input.credentials, ...init } : init

    calls.push({ url, init: merged })

    return handler(url, merged)
  }))
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.unstubAllEnvs()
})

const refreshCalls = () => calls.filter(c => c.url.endsWith('/portal/refresh'))
const meCalls = () => calls.filter(c => c.url.endsWith('/portal/me'))

describe('apiFetch', () => {
  it('uses the base URL from env, sends credentials and the bearer token', async () => {
    useAuthStore().setSession(authResponse('tok-1'))
    handler = () => json(200, { ok: true })

    await expect(apiFetch('/portal/me')).resolves.toEqual({ ok: true })

    expect(calls[0].url).toBe('http://api.test/portal/me')
    expect(calls[0].init.credentials).toBe('include')
    expect(header(calls[0].init, 'Authorization')).toBe('Bearer tok-1')
  })

  it('sends no Authorization header when signed out', async () => {
    handler = () => json(200, {})

    await apiFetch('/portal/me')

    expect(header(calls[0].init, 'Authorization')).toBeNull()
  })

  it('on 401 refreshes once and retries the request with the new token', async () => {
    const store = useAuthStore()

    store.setSession(authResponse('old'))
    handler = (url, init) => {
      if (url.endsWith('/portal/refresh'))
        return json(200, authResponse('new'))

      return header(init, 'Authorization') === 'Bearer new' ? json(200, { ok: 1 }) : json(401, { error: 'x' })
    }

    await expect(apiFetch('/portal/me')).resolves.toEqual({ ok: 1 })

    expect(refreshCalls()).toHaveLength(1)
    expect(meCalls()).toHaveLength(2)
    expect(store.accessToken).toBe('new')
  })

  it('concurrent 401s share a single in-flight refresh', async () => {
    useAuthStore().setSession(authResponse('old'))

    let release!: () => void

    const gate = new Promise<void>(resolve => {
      release = resolve
    })

    handler = async (url, init) => {
      if (url.endsWith('/portal/refresh')) {
        await gate

        return json(200, authResponse('new'))
      }

      return header(init, 'Authorization') === 'Bearer new' ? json(200, { ok: 1 }) : json(401, { error: 'x' })
    }

    const all = Promise.all([apiFetch('/portal/me'), apiFetch('/portal/me'), apiFetch('/portal/me')])

    await vi.waitFor(() => expect(refreshCalls()).toHaveLength(1))
    release()

    await expect(all).resolves.toHaveLength(3)
    expect(refreshCalls()).toHaveLength(1)
  })

  it('retries only once: a second 401 is thrown', async () => {
    useAuthStore().setSession(authResponse('old'))
    handler = url => url.endsWith('/portal/refresh') ? json(200, authResponse('new')) : json(401, { error: 'x' })

    await expect(apiFetch('/portal/me')).rejects.toMatchObject({ status: 401 })

    expect(refreshCalls()).toHaveLength(1)
    expect(meCalls()).toHaveLength(2)
  })

  it('refresh failure clears the session and rethrows the 401', async () => {
    const store = useAuthStore()

    store.setSession(authResponse('old'))
    handler = () => json(401, { error: 'x' })

    await expect(apiFetch('/portal/me')).rejects.toMatchObject({ status: 401 })

    expect(store.accessToken).toBeNull()
    expect(store.user).toBeNull()
    expect(store.status).toBe('anonymous')
  })

  it('does not try to refresh when the login request itself returns 401', async () => {
    handler = () => json(401, { error: 'Tên đăng nhập hoặc mật khẩu không đúng' })

    await expect(apiFetch('/portal/login', { method: 'POST', body: {} })).rejects.toMatchObject({ status: 401 })

    expect(refreshCalls()).toHaveLength(0)
  })
})

describe('refreshSession', () => {
  it('posts with credentials and the X-Requested-With header, then stores the session', async () => {
    handler = () => json(200, authResponse('fresh'))

    await expect(refreshSession()).resolves.toBe(true)

    const call = refreshCalls()[0]

    expect(call.url).toBe('http://api.test/portal/refresh')
    expect(call.init.method).toBe('POST')
    expect(call.init.credentials).toBe('include')
    expect(header(call.init, 'X-Requested-With')).toBe('user-portal')
    expect(useAuthStore().accessToken).toBe('fresh')
    expect(useAuthStore().status).toBe('authenticated')
  })

  it('returns false and clears the session when refresh is rejected', async () => {
    useAuthStore().setSession(authResponse('old'))
    handler = () => json(401, { error: 'x' })

    await expect(refreshSession()).resolves.toBe(false)
    expect(useAuthStore().status).toBe('anonymous')
  })
})

describe('apiFetch on 403', () => {
  it('clears the session, notifies the forbidden handler and rethrows', async () => {
    const { setForbiddenHandler } = await import('@/utils/api')
    const onForbidden = vi.fn()

    setForbiddenHandler(onForbidden)
    useAuthStore().setSession(authResponse('tok'))
    handler = () => json(403, { error: 'Bạn không có quyền truy cập' })

    await expect(apiFetch('/portal/me')).rejects.toMatchObject({ status: 403 })

    expect(onForbidden).toHaveBeenCalledTimes(1)
    expect(useAuthStore().status).toBe('anonymous')
    expect(refreshCalls()).toHaveLength(0)
  })

  it('a 403 from an auth endpoint (inactive account at sign-in) is a sign-in error, not a lost session', async () => {
    const { setForbiddenHandler } = await import('@/utils/api')
    const onForbidden = vi.fn()

    setForbiddenHandler(onForbidden)
    handler = () => json(403, { error: 'Tài khoản chưa được kích hoạt' })

    await expect(apiFetch('/portal/login', { method: 'POST', body: {} })).rejects.toMatchObject({ status: 403 })

    expect(onForbidden).not.toHaveBeenCalled()
    expect(refreshCalls()).toHaveLength(0)
  })

  it('a 403 from an auth endpoint does not clear an existing session', async () => {
    const { setForbiddenHandler } = await import('@/utils/api')
    const onForbidden = vi.fn()

    setForbiddenHandler(onForbidden)
    useAuthStore().setSession(authResponse('tok'))
    handler = () => json(403, { error: 'Tài khoản chưa được kích hoạt' })

    await expect(apiFetch('/portal/login', { method: 'POST', body: {} })).rejects.toMatchObject({ status: 403 })

    expect(onForbidden).not.toHaveBeenCalled()
    expect(useAuthStore().status).toBe('authenticated')
  })
})
