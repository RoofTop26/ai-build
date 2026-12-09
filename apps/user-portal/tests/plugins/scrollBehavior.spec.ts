import { describe, expect, it } from 'vitest'
import type { RouteLocationNormalized } from 'vue-router'
import { scrollBehavior } from '@/plugins/1.router/scrollBehavior'

const to = (hash: string) => ({ hash } as unknown as RouteLocationNormalized)

describe('scrollBehavior', () => {
  it('scrolls to an element anchor', () => {
    expect(scrollBehavior(to('#pricing'))).toEqual({ el: '#pricing', behavior: 'smooth', top: 60 })
  })

  it('never treats a reset token fragment as an element selector', () => {
    expect(scrollBehavior(to('#token=eyJhbGciOiJIUzI1NiJ9.payload.sig'))).toEqual({ top: 0 })
  })

  it('scrolls to the top when there is no hash', () => {
    expect(scrollBehavior(to(''))).toEqual({ top: 0 })
  })
})
