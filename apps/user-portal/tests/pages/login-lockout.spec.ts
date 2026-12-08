import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authResponse, installFetchMock, json } from '../support/fetchMock'
import { mountPage } from '../support/mountPage'
import LoginPage from '@/pages/login.vue'

let mock: ReturnType<typeof installFetchMock>

beforeEach(() => {
  // setImmediate stays real so flushPromises keeps working.
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] })
  mock = installFetchMock()
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

const loginCalls = () => mock.calls.filter(c => c.url.endsWith('/portal/login'))

type Wrapper = Awaited<ReturnType<typeof mountPage>>['wrapper']

async function fillAndSubmit(wrapper: Wrapper, username = 'alice', password = 'secret') {
  await wrapper.find('input[name="username"]').setValue(username)
  await wrapper.find('input[name="password"]').setValue(password)
  await wrapper.find('form').trigger('submit')
  await flushPromises()
}

const submitDisabled = (wrapper: Wrapper) =>
  wrapper.find('button[type="submit"]').classes().includes('v-btn--disabled')

describe('login page: temporary lockout (US2)', () => {
  it('shows the Vietnamese lock message with the retry time and disables submit', async () => {
    mock.setHandler(() => json(429, { error: 'x' }, { 'Retry-After': '120' }))

    const { wrapper } = await mountPage(LoginPage)

    await fillAndSubmit(wrapper)

    expect(wrapper.text()).toContain('Bạn đã đăng nhập sai quá nhiều lần. Vui lòng thử lại sau 2 phút')
    expect(submitDisabled(wrapper)).toBe(true)
  })

  it('sends no request while locked', async () => {
    mock.setHandler(() => json(429, { error: 'x' }, { 'Retry-After': '120' }))

    const { wrapper } = await mountPage(LoginPage)

    await fillAndSubmit(wrapper)
    await wrapper.find('form').trigger('submit')
    await flushPromises()

    expect(loginCalls()).toHaveLength(1)
  })

  it('counts the remaining time down', async () => {
    mock.setHandler(() => json(429, { error: 'x' }, { 'Retry-After': '120' }))

    const { wrapper } = await mountPage(LoginPage)

    await fillAndSubmit(wrapper)
    await vi.advanceTimersByTimeAsync(61_000)

    expect(wrapper.text()).toContain('Vui lòng thử lại sau 1 phút')
  })

  it('re-enables submit once the lock period has elapsed', async () => {
    mock.setHandler(() => json(429, { error: 'x' }, { 'Retry-After': '120' }))

    const { wrapper, router } = await mountPage(LoginPage)

    await fillAndSubmit(wrapper)
    await vi.advanceTimersByTimeAsync(120_000)
    await flushPromises()

    expect(submitDisabled(wrapper)).toBe(false)
    expect(wrapper.text()).not.toContain('Bạn đã đăng nhập sai quá nhiều lần')

    mock.setHandler(() => json(200, authResponse('tok')))
    await wrapper.find('form').trigger('submit')
    await flushPromises()

    expect(loginCalls()).toHaveLength(2)
    expect(router.currentRoute.value.path).toBe('/')
  })
})
