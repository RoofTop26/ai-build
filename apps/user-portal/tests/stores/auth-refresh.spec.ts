import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authResponse, installFetchMock, json } from '../support/fetchMock'
import { useAuthStore } from '@/stores/auth'
import { refreshSession, setSessionEndedHandler } from '@/utils/api'

let mock: ReturnType<typeof installFetchMock>
let onSessionEnded: ReturnType<typeof vi.fn>

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] })
  setActivePinia(createPinia())
  mock = installFetchMock()
  onSessionEnded = vi.fn()
  setSessionEndedHandler(onSessionEnded)
})

afterEach(() => {
  useAuthStore().clearSession()
  setSessionEndedHandler(null)
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

const refreshCalls = () => mock.calls.filter(c => c.url.endsWith('/portal/refresh'))

describe('auth store: session renewal (US3)', () => {
  it('renews silently about 60 s before the access token expires', async () => {
    mock.setHandler(() => json(200, authResponse('renewed')))

    const store = useAuthStore()

    store.setSession(authResponse('first')) // expiresIn 900 s
    await vi.advanceTimersByTimeAsync(839_000)
    expect(refreshCalls()).toHaveLength(0)

    await vi.advanceTimersByTimeAsync(1_000)
    expect(refreshCalls()).toHaveLength(1)
    expect(store.accessToken).toBe('renewed')
  })

  it('keeps renewing: each new token schedules the next renewal', async () => {
    mock.setHandler(() => json(200, authResponse('again')))

    useAuthStore().setSession(authResponse('first'))
    await vi.advanceTimersByTimeAsync(840_000 * 3)

    expect(refreshCalls()).toHaveLength(3)
  })

  it('signing out cancels the scheduled renewal', async () => {
    const store = useAuthStore()

    store.setSession(authResponse('first'))
    store.clearSession()
    await vi.advanceTimersByTimeAsync(900_000)

    expect(refreshCalls()).toHaveLength(0)
  })

  it('init() restores the session after a page reload', async () => {
    mock.setHandler(() => json(200, authResponse('restored')))

    const store = useAuthStore()

    await expect(store.init()).resolves.toBe(true)
    expect(store.isAuthenticated).toBe(true)
    expect(store.user?.username).toBe('user')
  })

  it('init() does not call the server when a session is already in memory', async () => {
    const store = useAuthStore()

    store.setSession(authResponse('tok'))
    await expect(store.init()).resolves.toBe(true)
    expect(refreshCalls()).toHaveLength(0)
  })

  it('concurrent callers share one refresh request', async () => {
    let release!: (r: Response) => void

    mock.setHandler(() => new Promise<Response>(resolve => {
      release = resolve
    }))

    const store = useAuthStore()
    const results = Promise.all([store.init(), store.init(), refreshSession()])

    await vi.advanceTimersByTimeAsync(0)
    release(json(200, authResponse('shared')))

    await expect(results).resolves.toEqual([true, true, true])
    expect(refreshCalls()).toHaveLength(1)
  })

  it('retries a failed renewal once after ~500 ms (another tab may have just rotated the cookie)', async () => {
    const responses = [json(401, { error: 'x' }), json(200, authResponse('from-other-tab'))]

    mock.setHandler(() => responses.shift()!)

    const store = useAuthStore()

    store.setSession(authResponse('first'))

    const result = refreshSession()

    await vi.advanceTimersByTimeAsync(499)
    expect(refreshCalls()).toHaveLength(1)

    await vi.advanceTimersByTimeAsync(1)
    await expect(result).resolves.toBe(true)
    expect(refreshCalls()).toHaveLength(2)
    expect(store.accessToken).toBe('from-other-tab')
    expect(onSessionEnded).not.toHaveBeenCalled()
  })

  it('after the retry also fails, clears the session and reports that it ended', async () => {
    mock.setHandler(() => json(401, { error: 'x' }))

    const store = useAuthStore()

    store.setSession(authResponse('first'))

    const result = refreshSession()

    await vi.advanceTimersByTimeAsync(500)

    await expect(result).resolves.toBe(false)
    expect(refreshCalls()).toHaveLength(2)
    expect(store.status).toBe('anonymous')
    expect(store.accessToken).toBeNull()
    expect(onSessionEnded).toHaveBeenCalledOnce()
  })

  it('a visitor without a session is not retried and gets no "session ended" notice', async () => {
    mock.setHandler(() => json(401, { error: 'x' }))

    await expect(useAuthStore().init()).resolves.toBe(false)
    expect(refreshCalls()).toHaveLength(1)
    expect(onSessionEnded).not.toHaveBeenCalled()
  })
})
