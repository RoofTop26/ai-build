import { START_LOCATION } from 'vue-router'
import type { RouteLocationNormalized, RouteLocationRaw, Router } from 'vue-router'
import { store as pinia } from '@/plugins/2.pinia'
import { useAuthStore } from '@/stores/auth'
import { setForbiddenHandler, setSessionEndedHandler } from '@/utils/api'

type AuthStore = ReturnType<typeof useAuthStore>

export interface GuardDeps {
  store: AuthStore
  refresh: () => Promise<boolean>

  /** True for the first navigation after a page load, when the in-memory session is always empty. */
  initial?: boolean
}

/** Only same-app absolute paths are accepted as post-login targets (no //host or scheme). */
export function safeRedirect(target: unknown): string {
  return typeof target === 'string' && target.startsWith('/') && !target.startsWith('//') && !target.includes('\\')
    ? target
    : '/'
}

/**
 * Every route needs a signed-in portal user (role USER) unless it has `meta.public` (001 research R9, 002 US5).
 * Signed-out visitors get one silent refresh attempt, then go to /login?to=<requested path>.
 * A signed-in user is sent away from /login and /forgot-password. Opening /login by a page load also tries the refresh cookie once, so a signed-in visitor is sent on; an in-app
 * navigation to /login (e.g. right after sign-out) never does.
 */
export async function authGuard(to: RouteLocationNormalized, { store, refresh, initial = false }: GuardDeps): Promise<true | RouteLocationRaw> {
  if (to.meta.public) {
    if (to.path === '/login' && initial && !store.isAuthenticated)
      await refresh()

    if ((to.path === '/login' || to.path === '/forgot-password') && store.isAuthenticated && store.isUser)
      return { path: safeRedirect(to.query.to) }

    return true
  }

  if (!store.isAuthenticated)
    await refresh()

  if (!store.isAuthenticated)
    return { path: '/login', query: { to: to.fullPath } }

  if (!store.isUser) {
    store.clearSession()

    return { path: '/login', query: { denied: '1' } }
  }

  return true
}

export function setupAuthGuard(router: Router) {
  const store = useAuthStore(pinia)

  router.beforeEach((to, from) => authGuard(to, { store, refresh: () => store.init(), initial: from === START_LOCATION }))
  setForbiddenHandler(() => {
    router.replace({ path: '/login', query: { denied: '1' } })
  })
  setSessionEndedHandler(() => {
    const current = router.currentRoute.value

    if (!current.meta.public)
      router.replace({ path: '/login', query: { expired: '1', to: current.fullPath } })
  })
}
