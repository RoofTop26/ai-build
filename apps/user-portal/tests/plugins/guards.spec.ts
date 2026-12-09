import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { RouteLocationNormalized } from 'vue-router'
import { authResponse } from '../support/fetchMock'
import { authGuard } from '@/plugins/1.router/guards'
import { useAuthStore } from '@/stores/auth'

function route(path: string, opts: { public?: boolean; query?: Record<string, string> } = {}) {
  const query = opts.query ?? {}
  const search = new URLSearchParams(query).toString()

  return {
    path,
    fullPath: search ? `${path}?${search}` : path,
    query,
    meta: opts.public ? { public: true } : {},
  } as unknown as RouteLocationNormalized
}

let store: ReturnType<typeof useAuthStore>

beforeEach(() => {
  setActivePinia(createPinia())
  store = useAuthStore()
})

describe('authGuard', () => {
  it('lets anyone open a public page', async () => {
    const refresh = vi.fn()

    await expect(authGuard(route('/login', { public: true }), { store, refresh })).resolves.toBe(true)
    expect(refresh).not.toHaveBeenCalled()
  })

  it('redirects a signed-out visitor to /login with the requested path after one refresh attempt', async () => {
    const refresh = vi.fn().mockResolvedValue(false)

    const result = await authGuard(route('/second-page', { query: { tab: '2' } }), { store, refresh })

    expect(refresh).toHaveBeenCalledTimes(1)
    expect(result).toEqual({ path: '/login', query: { to: '/second-page?tab=2' } })
  })

  it('lets the visitor in when the silent refresh restores the session', async () => {
    const refresh = vi.fn(async () => {
      store.setSession(authResponse('t'))

      return true
    })

    await expect(authGuard(route('/'), { store, refresh })).resolves.toBe(true)
  })

  it('lets a signed-in user in without refreshing', async () => {
    store.setSession(authResponse('t'))

    const refresh = vi.fn()

    await expect(authGuard(route('/'), { store, refresh })).resolves.toBe(true)
    expect(refresh).not.toHaveBeenCalled()
  })

  it('denies a signed-in session without the USER role', async () => {
    store.setSession({ ...authResponse('t'), user: { id: 2, username: 'boss', role: 'ADMIN' as never } })

    const result = await authGuard(route('/'), { store, refresh: vi.fn() })

    expect(result).toEqual({ path: '/login', query: { denied: '1' } })
    expect(store.status).toBe('anonymous')
  })

  it('sends a signed-in user away from /login to the home page', async () => {
    store.setSession(authResponse('t'))

    await expect(authGuard(route('/login', { public: true }), { store, refresh: vi.fn() })).resolves.toEqual({ path: '/' })
  })

  it('sends a signed-in user away from /forgot-password to the home page', async () => {
    store.setSession(authResponse('t'))

    await expect(authGuard(route('/forgot-password', { public: true }), { store, refresh: vi.fn() })).resolves.toEqual({ path: '/' })
  })

  it('lets a signed-out visitor open /forgot-password without a refresh attempt', async () => {
    const refresh = vi.fn()

    await expect(authGuard(route('/forgot-password', { public: true }), { store, refresh, initial: true })).resolves.toBe(true)
    expect(refresh).not.toHaveBeenCalled()
  })

  it('on a page load of /login, restores the session from the cookie and leaves /login', async () => {
    const refresh = vi.fn(async () => {
      store.setSession(authResponse('restored'))

      return true
    })

    await expect(authGuard(route('/login', { public: true, query: { to: '/second-page' } }), { store, refresh, initial: true }))
      .resolves.toEqual({ path: '/second-page' })
    expect(refresh).toHaveBeenCalledTimes(1)
  })

  it('on a page load of /login without a valid cookie, shows the login page', async () => {
    const refresh = vi.fn(async () => false)

    await expect(authGuard(route('/login', { public: true }), { store, refresh, initial: true })).resolves.toBe(true)
    expect(refresh).toHaveBeenCalledTimes(1)
  })

  it('does not try the cookie when navigating to /login inside the app (e.g. after sign-out)', async () => {
    const refresh = vi.fn(async () => true)

    await expect(authGuard(route('/login', { public: true }), { store, refresh, initial: false })).resolves.toBe(true)
    expect(refresh).not.toHaveBeenCalled()
  })

  it('sends a signed-in user away from /login to a safe ?to= target only', async () => {
    store.setSession(authResponse('t'))

    await expect(authGuard(route('/login', { public: true, query: { to: '/second-page' } }), { store, refresh: vi.fn() }))
      .resolves.toEqual({ path: '/second-page' })
    await expect(authGuard(route('/login', { public: true, query: { to: '//evil.example' } }), { store, refresh: vi.fn() }))
      .resolves.toEqual({ path: '/' })
  })
})

describe('safeRedirect', () => {
  it('accepts same-app absolute paths only', async () => {
    const { safeRedirect } = await import('@/plugins/1.router/guards')

    expect(safeRedirect('/second-page?x=1')).toBe('/second-page?x=1')
    expect(safeRedirect('//evil.example')).toBe('/')
    expect(safeRedirect('/\\evil.example')).toBe('/')
    expect(safeRedirect('https://evil.example')).toBe('/')
    expect(safeRedirect(undefined)).toBe('/')
    expect(safeRedirect(['/a'])).toBe('/')
  })
})
