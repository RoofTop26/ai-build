import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { createVuetify } from 'vuetify'
import { authResponse, header, installFetchMock, json } from '../support/fetchMock'
import UserProfile from '@/layouts/components/UserProfile.vue'
import { useAuthStore } from '@/stores/auth'

class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}

let mock: ReturnType<typeof installFetchMock>

beforeEach(() => {
  vi.stubGlobal('ResizeObserver', ResizeObserverStub)
  mock = installFetchMock()
})

afterEach(() => {
  useAuthStore().clearSession()
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

const Blank = { template: '<div />' }

async function mountMenu(name: string | null = 'Nguyễn Văn An') {
  const pinia = createPinia()

  setActivePinia(pinia)

  const session = authResponse('tok', 'nguoidung')

  useAuthStore().setSession({ ...session, user: { ...session.user, name } })

  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/', component: Blank }, { path: '/login', component: Blank }],
  })

  await router.push('/')
  await router.isReady()

  // VMenu is stubbed to render its content inline: these tests cover the sign-out behavior, not Vuetify's overlay.
  const wrapper = mount(UserProfile, {
    global: { plugins: [pinia, router, createVuetify()], stubs: { VMenu: { template: '<div class="menu-stub"><slot /></div>' } } },
    attachTo: document.body,
  })

  await flushPromises()

  return { wrapper, router }
}

function signOutItem() {
  const item = [...document.querySelectorAll<HTMLElement>('.v-list-item')].find(el => el.textContent?.includes('Đăng xuất'))

  if (!item)
    throw new Error('sign-out item not found')

  return item
}

const logoutCalls = () => mock.calls.filter(c => c.url.endsWith('/portal/logout'))

describe('user menu: sign out (US4)', () => {
  it('shows the signed-in user name and a Vietnamese sign-out item', async () => {
    await mountMenu()

    expect(document.body.textContent).toContain('Nguyễn Văn An')
    expect(document.body.textContent).toContain('Đăng xuất')
    expect(document.body.textContent).not.toContain('Logout')
    expect(document.body.textContent).not.toContain('John Doe')
    expect(document.body.textContent).not.toContain('Profile')
  })

  it('falls back to the username when the account has no name', async () => {
    await mountMenu(null)

    expect(document.body.textContent).toContain('nguoidung')
  })

  it('calls logout with the bearer token, clears the session and goes to /login', async () => {
    mock.setHandler(() => new Response(null, { status: 204 }))

    const { router } = await mountMenu()

    signOutItem().click()
    await flushPromises()

    expect(logoutCalls()).toHaveLength(1)
    expect(logoutCalls()[0].init.method).toBe('POST')
    expect(logoutCalls()[0].init.credentials).toBe('include')
    expect(header(logoutCalls()[0].init, 'Authorization')).toBe('Bearer tok')
    expect(useAuthStore().isAuthenticated).toBe(false)
    expect(useAuthStore().accessToken).toBeNull()
    expect(router.currentRoute.value.path).toBe('/login')
  })

  it('still clears local state and leaves when the server answers 401', async () => {
    mock.setHandler(url => url.endsWith('/portal/logout') ? json(401, { error: 'x' }) : json(500, {}))

    const { router } = await mountMenu()

    signOutItem().click()
    await flushPromises()

    expect(useAuthStore().isAuthenticated).toBe(false)
    expect(router.currentRoute.value.path).toBe('/login')

    // No refresh attempt for a logout that failed.
    expect(mock.calls.filter(c => c.url.endsWith('/portal/refresh'))).toHaveLength(0)
  })

  it('still clears local state when the network fails', async () => {
    mock.setHandler(() => Promise.reject(new TypeError('network down')))

    const { router } = await mountMenu()

    signOutItem().click()
    await flushPromises()

    expect(useAuthStore().isAuthenticated).toBe(false)
    expect(router.currentRoute.value.path).toBe('/login')
  })
})
