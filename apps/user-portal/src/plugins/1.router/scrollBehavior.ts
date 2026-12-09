import type { RouteLocationNormalized, RouterScrollBehavior } from 'vue-router'

/**
 * Scrolls to `#anchor` hashes, otherwise to the top. A `key=value` fragment such as the password reset link's
 * `#token=<jwt>` is data, not an element id: using it as a selector would make vue-router log it in a warning.
 */
export const scrollBehavior = ((to: RouteLocationNormalized) => {
  if (to.hash && !to.hash.includes('='))
    return { el: to.hash, behavior: 'smooth', top: 60 }

  return { top: 0 }
}) satisfies RouterScrollBehavior
