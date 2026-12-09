import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authResponse, installFetchMock, json } from '../support/fetchMock'
import { mountPage } from '../support/mountPage'
import LoginPage from '@/pages/login.vue'
import { useAuthStore } from '@/stores/auth'
import { RESET_MESSAGES } from '@/utils/passwordReset'

let mock: ReturnType<typeof installFetchMock>

beforeEach(() => {
  mock = installFetchMock()
})

afterEach(() => {
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

const loginCalls = () => mock.calls.filter(c => c.url.endsWith('/portal/login'))

async function fillAndSubmit(wrapper: Awaited<ReturnType<typeof mountPage>>['wrapper'], username: string, password: string) {
  await wrapper.find('input[name="username"]').setValue(username)
  await wrapper.find('input[name="password"]').setValue(password)
  await wrapper.find('form').trigger('submit')
  await flushPromises()
}

describe('login page', () => {
  it('is in Vietnamese and has no unused Vuexy links', async () => {
    const { wrapper } = await mountPage(LoginPage)
    const text = wrapper.text()

    expect(text).toContain('Đăng nhập')
    expect(text).toContain('Tên đăng nhập')
    expect(text).toContain('Mật khẩu')
    for (const english of ['Welcome', 'Remember me', 'Forgot Password', 'Create an account', 'Login'])
      expect(text).not.toContain(english)
  })

  it('validates empty fields without calling the server', async () => {
    const { wrapper } = await mountPage(LoginPage)

    await wrapper.find('form').trigger('submit')
    await flushPromises()

    expect(wrapper.text()).toContain('Vui lòng nhập tên đăng nhập')
    expect(wrapper.text()).toContain('Vui lòng nhập mật khẩu')
    expect(loginCalls()).toHaveLength(0)
  })

  it('shows the generic error message on wrong credentials', async () => {
    mock.setHandler(() => json(401, { error: 'x' }))

    const { wrapper, router } = await mountPage(LoginPage)

    await fillAndSubmit(wrapper, 'alice', 'wrong')

    expect(wrapper.text()).toContain('Tên đăng nhập hoặc mật khẩu không đúng')
    expect(router.currentRoute.value.path).toBe('/login')
  })

  it('shows a distinct message when the server is unavailable', async () => {
    mock.setHandler(() => json(503, { error: 'x' }))

    const { wrapper } = await mountPage(LoginPage)

    await fillAndSubmit(wrapper, 'alice', 'secret')

    expect(wrapper.text()).toContain('Hệ thống đang bận, vui lòng thử lại sau')
  })

  it('blocks repeated submits while the request is pending', async () => {
    let release!: (r: Response) => void

    mock.setHandler(() => new Promise<Response>(resolve => {
      release = resolve
    }))

    const { wrapper } = await mountPage(LoginPage)

    await fillAndSubmit(wrapper, 'alice', 'secret')
    await wrapper.find('form').trigger('submit')
    await wrapper.find('form').trigger('submit')
    await flushPromises()

    expect(loginCalls()).toHaveLength(1)
    expect(wrapper.find('button[type="submit"]').classes()).toContain('v-btn--disabled')

    release(json(401, { error: 'x' }))
    await flushPromises()
    expect(wrapper.find('button[type="submit"]').classes()).not.toContain('v-btn--disabled')
  })

  it('goes to the home page after signing in', async () => {
    mock.setHandler(() => json(200, authResponse('tok')))

    const { wrapper, router } = await mountPage(LoginPage)

    await fillAndSubmit(wrapper, 'alice', 'secret')

    expect(router.currentRoute.value.path).toBe('/')
    expect(useAuthStore().isAuthenticated).toBe(true)
  })

  it('returns to the requested page after signing in', async () => {
    mock.setHandler(() => json(200, authResponse('tok')))

    const { wrapper, router } = await mountPage(LoginPage, '/login?to=/second-page')

    await fillAndSubmit(wrapper, 'alice', 'secret')

    expect(router.currentRoute.value.path).toBe('/second-page')
  })

  it('ignores an external ?to= target', async () => {
    mock.setHandler(() => json(200, authResponse('tok')))

    const { wrapper, router } = await mountPage(LoginPage, '/login?to=//evil.example/x')

    await fillAndSubmit(wrapper, 'alice', 'secret')

    expect(router.currentRoute.value.path).toBe('/')
  })

  it('explains why the visitor was sent back to login', async () => {
    const { wrapper } = await mountPage(LoginPage, '/login?denied=1')

    expect(wrapper.text()).toContain('Bạn không có quyền truy cập')
  })

  it('tells the user the session has ended after ?expired=1', async () => {
    const { wrapper } = await mountPage(LoginPage, '/login?expired=1')

    expect(wrapper.text()).toContain('Phiên đăng nhập đã kết thúc, vui lòng đăng nhập lại')
  })

  it('links to the forgot-password page', async () => {
    const { wrapper } = await mountPage(LoginPage)
    const link = wrapper.findAll('a').find(a => a.text() === 'Quên mật khẩu?')

    expect(link).toBeDefined()
    expect(link!.attributes('href')).toBe('/forgot-password')
  })

  it('shows a success notice after ?reset=1', async () => {
    const { wrapper } = await mountPage(LoginPage, '/login?reset=1')
    const alert = wrapper.find('.v-alert')

    expect(alert.text()).toContain(RESET_MESSAGES.success)
    expect(alert.classes().join(' ')).toContain('text-success')
  })

  it('shows no success notice without ?reset=1', async () => {
    const { wrapper } = await mountPage(LoginPage)

    expect(wrapper.text()).not.toContain(RESET_MESSAGES.success)
  })

  it('shows the account-not-activated message for an inactive account', async () => {
    mock.setHandler(() => json(403, { error: 'Tài khoản chưa được kích hoạt' }))

    const { wrapper, router } = await mountPage(LoginPage)

    await fillAndSubmit(wrapper, 'pending', 'secret')

    expect(wrapper.text()).toContain('Tài khoản chưa được kích hoạt')
    expect(wrapper.text()).not.toContain('Tên đăng nhập hoặc mật khẩu không đúng')
    expect(router.currentRoute.value.path).toBe('/login')
  })

  it('has no remember-me, social login or sign-up elements', async () => {
    const { wrapper } = await mountPage(LoginPage)

    expect(wrapper.find('input[type="checkbox"]').exists()).toBe(false)
    expect(wrapper.findAll('a').filter(a => a.attributes('href')?.includes('register')).length).toBe(0)
    expect(wrapper.text()).not.toMatch(/Ghi nhớ|Tạo tài khoản|Đăng ký|Google|Facebook|Twitter|GitHub/)
    expect(wrapper.find('input[name="email"]').exists()).toBe(false)
  })
})
