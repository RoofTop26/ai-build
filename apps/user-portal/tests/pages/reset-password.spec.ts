import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authResponse, installFetchMock, json } from '../support/fetchMock'
import { mountPage } from '../support/mountPage'
import ResetPasswordPage from '@/pages/reset-password.vue'
import { useAuthStore } from '@/stores/auth'
import { RESET_MESSAGES } from '@/utils/passwordReset'

let mock: ReturnType<typeof installFetchMock>

beforeEach(() => {
  mock = installFetchMock()
  window.history.replaceState(null, '', '/login#token=abc')
})

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
  window.history.replaceState(null, '', '/')
})

const calls = () => mock.calls.filter(c => c.url.endsWith('/portal/reset-password'))

async function submit(wrapper: Awaited<ReturnType<typeof mountPage>>['wrapper'], password?: string, confirm = password) {
  if (password !== undefined) {
    await wrapper.find('input[name="newPassword"]').setValue(password)
    await wrapper.find('input[name="confirmPassword"]').setValue(confirm)
  }
  await wrapper.find('form').trigger('submit')
  await flushPromises()
}

describe('reset-password page', () => {
  it('is in Vietnamese with a link back to /login', async () => {
    const { wrapper } = await mountPage(ResetPasswordPage)
    const text = wrapper.text()

    for (const label of ['Đặt lại mật khẩu 🔒', 'Mật khẩu mới', 'Xác nhận mật khẩu', 'Đặt mật khẩu mới', 'Quay lại đăng nhập'])
      expect(text).toContain(label)
    expect(wrapper.find('a[href="/login"]').exists()).toBe(true)
    for (const english of ['Reset Password', 'New Password', 'Confirm Password', 'Back to login'])
      expect(text).not.toContain(english)
  })

  it('reads the token from the fragment and removes it from the URL', async () => {
    const replaceState = vi.spyOn(window.history, 'replaceState')

    await mountPage(ResetPasswordPage)

    expect(replaceState).toHaveBeenCalled()
    expect(window.location.href).not.toContain('abc')
    expect(window.location.hash).toBe('')
  })

  it('removes the token from the router state as well', async () => {
    const { router } = await mountPage(ResetPasswordPage, '/login?x=1#token=abc')

    await flushPromises()

    expect(router.currentRoute.value.hash).toBe('')
    expect(router.currentRoute.value.fullPath).not.toContain('abc')
    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query).toEqual({ x: '1' })
  })

  it('shows the invalid-link alert, hides the form and sends nothing when there is no token', async () => {
    window.history.replaceState(null, '', '/login')

    const { wrapper } = await mountPage(ResetPasswordPage)

    expect(wrapper.text()).toContain(RESET_MESSAGES.invalidLink)
    expect(wrapper.find('a[href="/forgot-password"]').exists()).toBe(true)
    expect(wrapper.find('form').exists()).toBe(false)
    expect(calls()).toHaveLength(0)
  })

  it('shows a field error and sends nothing for an empty password', async () => {
    const { wrapper } = await mountPage(ResetPasswordPage)

    await submit(wrapper, '', '')

    expect(wrapper.text()).toContain('Vui lòng nhập mật khẩu mới')
    expect(calls()).toHaveLength(0)
  })

  it('shows a field error and sends nothing for a password shorter than 6 characters', async () => {
    const { wrapper } = await mountPage(ResetPasswordPage)

    await submit(wrapper, '12345')

    expect(wrapper.text()).toContain('Mật khẩu phải có ít nhất 6 ký tự')
    expect(calls()).toHaveLength(0)
  })

  it('counts UTF-8 bytes: 25 Vietnamese characters (75 bytes) are too long, 24 (72 bytes) pass', async () => {
    const { wrapper } = await mountPage(ResetPasswordPage)

    await submit(wrapper, 'ệ'.repeat(25)) // 3 bytes each

    expect(wrapper.text()).toContain('Mật khẩu tối đa 72 byte')
    expect(calls()).toHaveLength(0)

    mock.setHandler(() => new Response(null, { status: 204 }))
    await submit(wrapper, 'ệ'.repeat(24))

    expect(wrapper.text()).not.toContain('Mật khẩu tối đa 72 byte')
    expect(calls()).toHaveLength(1)
  })

  it('shows a field error and sends nothing when the confirmation does not match', async () => {
    const { wrapper } = await mountPage(ResetPasswordPage)

    await submit(wrapper, 'secret1', 'secret2')

    expect(wrapper.text()).toContain('Mật khẩu xác nhận không khớp')
    expect(calls()).toHaveLength(0)
  })

  it('on success clears the session and goes to /login?reset=1', async () => {
    mock.setHandler(() => new Response(null, { status: 204 }))

    const { wrapper, router } = await mountPage(ResetPasswordPage)
    const auth = useAuthStore()

    auth.setSession(authResponse('t'))
    expect(auth.isAuthenticated).toBe(true)

    await submit(wrapper, 'secret1')

    expect(JSON.parse(calls()[0].init.body as string)).toEqual({ token: 'abc', newPassword: 'secret1' })
    expect(auth.isAuthenticated).toBe(false)
    expect(auth.user).toBeNull()
    expect(router.currentRoute.value.fullPath).toBe('/login?reset=1')
  })

  it('shows the invalid-link alert with a link to /forgot-password on 400 invalid link', async () => {
    mock.setHandler(() => json(400, { error: RESET_MESSAGES.invalidLink }))

    const { wrapper } = await mountPage(ResetPasswordPage)

    await submit(wrapper, 'secret1')

    expect(wrapper.text()).toContain(RESET_MESSAGES.invalidLink)
    expect(wrapper.find('a[href="/forgot-password"]').exists()).toBe(true)
    expect(wrapper.find('form').exists()).toBe(false)
  })

  it('shows the bad-request message on a 400 validation error and keeps the form', async () => {
    mock.setHandler(() => json(400, { error: 'x' }))

    const { wrapper } = await mountPage(ResetPasswordPage)

    await submit(wrapper, 'secret1')

    expect(wrapper.text()).toContain(RESET_MESSAGES.badRequest)
    expect(wrapper.find('form').exists()).toBe(true)
  })

  it('shows the rate-limited message on 429', async () => {
    mock.setHandler(() => json(429, { error: 'x' }, { 'Retry-After': '60' }))

    const { wrapper } = await mountPage(ResetPasswordPage)

    await submit(wrapper, 'secret1')

    expect(wrapper.text()).toContain(RESET_MESSAGES.rateLimited)
  })

  it('shows the unavailable message on 503', async () => {
    mock.setHandler(() => json(503, { error: 'x' }))

    const { wrapper } = await mountPage(ResetPasswordPage)

    await submit(wrapper, 'secret1')

    expect(wrapper.text()).toContain(RESET_MESSAGES.unavailable)
    expect(wrapper.find('form').exists()).toBe(true)
  })

  it('disables the button and sends one request while pending', async () => {
    let release!: (r: Response) => void

    mock.setHandler(() => new Promise<Response>(resolve => {
      release = resolve
    }))

    const { wrapper } = await mountPage(ResetPasswordPage)

    await submit(wrapper, 'secret1')
    expect(wrapper.find('button[type="submit"]').classes()).toContain('v-btn--disabled')

    await wrapper.find('form').trigger('submit')
    await flushPromises()
    expect(calls()).toHaveLength(1)

    release(new Response(null, { status: 204 }))
    await flushPromises()
  })
})
