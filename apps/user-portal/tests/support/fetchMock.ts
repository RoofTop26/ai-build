import { vi } from 'vitest'

export interface RecordedCall { url: string; init: RequestInit }
export type Handler = (url: string, init: RequestInit) => Response | Promise<Response>

export function json(status: number, body: unknown, headers: Record<string, string> = {}) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } })
}

export function header(init: RequestInit, name: string) {
  return new Headers(init.headers).get(name)
}

/** Replaces global fetch; returns the recorded calls and a setter for the handler. */
export function installFetchMock() {
  const calls: RecordedCall[] = []
  let handler: Handler = (_, __) => json(500, {})

  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url
    const merged = input instanceof Request ? { method: input.method, headers: input.headers, credentials: input.credentials, ...init } : init

    calls.push({ url, init: merged })

    return handler(url, merged)
  }))

  return {
    calls,
    setHandler(h: Handler) {
      handler = h
    },
  }
}

export const authResponse = (token: string, username = 'user') => ({
  accessToken: token,
  expiresIn: 900,
  user: { id: 1, username, name: 'Người dùng', role: 'USER' as const },
})
