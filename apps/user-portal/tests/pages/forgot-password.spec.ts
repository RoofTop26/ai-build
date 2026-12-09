import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { installFetchMock, json } from '../support/fetchMock'
import { mountPage } from '../support/mountPage'
import ForgotPasswordPage from '@/pages/forgot-password.vue'
import { RESET_MESSAGES } from '@/utils/passwordReset'

let mock: ReturnType<typeof installFetchMock>

beforeEach(() => {
  mock = installFetchMock()
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

const calls = () => mock.calls.filter(c => c.url.endsWith('/portal/forgot-password'))

async function submit(wrapper: Awaited<ReturnType<typeof mountPage>>['wrapper'], email?: string) {
  if (email !== undefined)
    await wrapper.find('input[name="email"]').setValue(email)
  await wrapper.find('form').trigger('submit')
  await flushPromises()
}

describe('forgot-password page', () => {
  it('is in Vietnamese with a link back to /login', async () => {
    const { wrapper } = await mountPage(ForgotPasswordPage)
    const text = wrapper.text()

    expect(text).toContain('Quên mật khẩu? 🔒')
    expect(text).toContain('Email')
    expect(text).toContain('Gửi liên kết đặt lại')
    expect(text).toContain('Quay lại đăng nhập')
    expect(wrapper.find('a[href="/login"]').text()).toContain('Quay lại đăng nhập')
    for (const english of ['Forgot Password', 'Send Reset Link', 'Back to login', 'we\'ll send'])
      expect(text).not.toContain(english)
  })

  it('shows a field error and sends nothing for an empty email', async () => {
    const { wrapper } = await mountPage(ForgotPasswordPage)

    await submit(wrapper, '')

    expect(wrapper.text()).toContain('Vui lòng nhập email')
    expect(calls()).toHaveLength(0)
  })

  it('shows a field error and sends nothing for a malformed email', async () => {
    const { wrapper } = await mountPage(ForgotPasswordPage)

    await submit(wrapper, 'not-an-email')

    expect(wrapper.text()).toContain('Email không hợp lệ')
    expect(calls()).toHaveLength(0)
  })

  it('shows the neutral message and disables the button for 60 s after a successful submit', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] })
    mock.setHandler(() => json(202, { message: RESET_MESSAGES.sent }))

    const { wrapper } = await mountPage(ForgotPasswordPage)

    await submit(wrapper, ' alice@example.com ')

    expect(calls()).toHaveLength(1)
    expect(JSON.parse(calls()[0].init.body as string)).toEqual({ email: 'alice@example.com' })
    expect(wrapper.text()).toContain(RESET_MESSAGES.sent)

    const button = () => wrapper.find('button[type="submit"]')

    expect(button().classes()).toContain('v-btn--disabled')

    await wrapper.find('form').trigger('submit')
    await flushPromises()
    expect(calls()).toHaveLength(1)

    vi.advanceTimersByTime(59_000)
    await flushPromises()
    expect(button().classes()).toContain('v-btn--disabled')

    vi.advanceTimersByTime(1_000)
    await flushPromises()
    expect(button().classes()).not.toContain('v-btn--disabled')
  })

  it('sends one request per click while pending', async () => {
    let release!: (r: Response) => void

    mock.setHandler(() => new Promise<Response>(resolve => {
      release = resolve
    }))

    const { wrapper } = await mountPage(ForgotPasswordPage)

    await submit(wrapper, 'alice@example.com')
    await wrapper.find('form').trigger('submit')
    await flushPromises()
    expect(calls()).toHaveLength(1)

    release(json(202, { message: RESET_MESSAGES.sent }))
    await flushPromises()
  })

  it('shows the rate-limited message on 429 and does not lock the button', async () => {
    mock.setHandler(() => json(429, { error: RESET_MESSAGES.rateLimited }, { 'Retry-After': '3600' }))

    const { wrapper } = await mountPage(ForgotPasswordPage)

    await submit(wrapper, 'alice@example.com')

    expect(wrapper.text()).toContain(RESET_MESSAGES.rateLimited)
    expect(wrapper.find('button[type="submit"]').classes()).not.toContain('v-btn--disabled')
  })

  it('shows the unavailable message on 503', async () => {
    mock.setHandler(() => json(503, { error: 'x' }))

    const { wrapper } = await mountPage(ForgotPasswordPage)

    await submit(wrapper, 'alice@example.com')

    expect(wrapper.text()).toContain(RESET_MESSAGES.unavailable)
    expect(wrapper.text()).not.toContain(RESET_MESSAGES.sent)
  })
})
