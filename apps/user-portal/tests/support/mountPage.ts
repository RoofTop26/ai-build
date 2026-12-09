import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { vi } from 'vitest'
import type { Component } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { createVuetify } from 'vuetify'

// jsdom gaps used by Vuetify. Installed per mount because tests call vi.unstubAllGlobals().
class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}

function stubBrowserApis() {
  vi.stubGlobal('ResizeObserver', ResizeObserverStub)
  vi.stubGlobal('IntersectionObserver', ResizeObserverStub)
  if (!window.matchMedia) {
    vi.stubGlobal('matchMedia', (query: string) => ({
      matches: false,
      media: query,
      onchange: null,
      addListener: () => {},
      removeListener: () => {},
      addEventListener: () => {},
      removeEventListener: () => {},
      dispatchEvent: () => false,
    }))
  }
}

const Blank = { template: '<div />' }

/** Mounts a page with Vuetify, a fresh Pinia and an in-memory router positioned at `path`. */
export async function mountPage(page: Component, path = '/login') {
  stubBrowserApis()

  const pinia = createPinia()

  setActivePinia(pinia)

  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: Blank },
      { path: '/second-page', component: Blank },
      { path: '/forgot-password', component: Blank },
      { path: '/login', component: page },
    ],
  })

  await router.push(path)
  await router.isReady()

  const vuetify = createVuetify()
  const wrapper = mount(page, { global: { plugins: [pinia, router, vuetify] }, attachTo: document.body })

  return { wrapper, router }
}
