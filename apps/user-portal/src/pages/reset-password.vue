<script setup lang="ts">
import type { VForm } from 'vuetify/components/VForm'
import { useGenerateImageVariant } from '@core/composable/useGenerateImageVariant'
import authV2ResetPasswordIllustrationDark from '@images/pages/auth-v2-reset-password-illustration-dark.png'
import authV2ResetPasswordIllustrationLight from '@images/pages/auth-v2-reset-password-illustration-light.png'
import authV2MaskDark from '@images/pages/misc-mask-dark.png'
import authV2MaskLight from '@images/pages/misc-mask-light.png'
import { VNodeRenderer } from '@layouts/components/VNodeRenderer'
import { themeConfig } from '@themeConfig'
import { useAuthStore } from '@/stores/auth'
import { PasswordResetError, RESET_MESSAGES, resetPassword } from '@/utils/passwordReset'

definePage({
  meta: {
    layout: 'blank',
    public: true,
  },
})

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()

// The token travels in the URL fragment so it never reaches a server log; take it out of the address bar at once,
// then out of the router's state (current route and history.state) too.
const token = readTokenFromFragment()

if (route.hash)
  router.replace({ path: route.path, query: route.query, hash: '' })

function readTokenFromFragment(): string {
  const value = new URLSearchParams(window.location.hash.replace(/^#/, '')).get('token') ?? ''

  if (window.location.hash)
    window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search)

  return value
}

const refVForm = ref<VForm>()
const form = ref({ newPassword: '', confirmPassword: '' })
const isPasswordVisible = ref(false)
const isConfirmPasswordVisible = ref(false)
const isSubmitting = ref(false)
const isInvalidLink = ref(!token)
const errorText = ref('')

const MAX_PASSWORD_BYTES = 72
const utf8Length = (v: string) => new TextEncoder().encode(v).length

const rules = {
  newPassword: [
    (v: string) => !!v || 'Vui lòng nhập mật khẩu mới',
    (v: string) => v.length >= 6 || 'Mật khẩu phải có ít nhất 6 ký tự',
    (v: string) => utf8Length(v) <= MAX_PASSWORD_BYTES || 'Mật khẩu tối đa 72 byte',
  ],
  confirmPassword: [
    (v: string) => v === form.value.newPassword || 'Mật khẩu xác nhận không khớp',
  ],
}

async function onSubmit() {
  if (isSubmitting.value)
    return

  const validation = await refVForm.value?.validate()
  if (!validation?.valid)
    return

  isSubmitting.value = true
  errorText.value = ''
  try {
    await resetPassword(token, form.value.newPassword)
    auth.clearSession()
    await router.push({ path: '/login', query: { reset: '1' } })
  }
  catch (error) {
    const kind = error instanceof PasswordResetError ? error.kind : 'unavailable'

    if (kind === 'invalid-link')
      isInvalidLink.value = true
    else if (kind === 'bad-request')
      errorText.value = RESET_MESSAGES.badRequest
    else if (kind === 'rate-limited')
      errorText.value = RESET_MESSAGES.rateLimited
    else
      errorText.value = RESET_MESSAGES.unavailable
  }
  finally {
    isSubmitting.value = false
  }
}

const authThemeImg = useGenerateImageVariant(authV2ResetPasswordIllustrationLight, authV2ResetPasswordIllustrationDark)

const authThemeMask = useGenerateImageVariant(authV2MaskLight, authV2MaskDark)
</script>

<template>
  <RouterLink to="/">
    <div class="auth-logo d-flex align-center gap-x-3">
      <VNodeRenderer :nodes="themeConfig.app.logo" />
      <h1 class="auth-title">
        {{ themeConfig.app.title }}
      </h1>
    </div>
  </RouterLink>

  <VRow
    class="auth-wrapper bg-surface"
    no-gutters
  >
    <VCol
      md="8"
      class="d-none d-md-flex"
    >
      <div class="position-relative bg-background w-100 me-0">
        <div
          class="d-flex align-center justify-center w-100 h-100"
          style="padding-inline: 150px;"
        >
          <VImg
            max-width="451"
            :src="authThemeImg"
            class="auth-illustration mt-16 mb-2"
          />
        </div>

        <img
          class="auth-footer-mask"
          :src="authThemeMask"
          alt="auth-footer-mask"
          height="280"
          width="100"
        >
      </div>
    </VCol>

    <VCol
      cols="12"
      md="4"
      class="d-flex align-center justify-center"
    >
      <VCard
        flat
        :max-width="500"
        class="mt-12 mt-sm-0 pa-6"
      >
        <VCardText>
          <h4 class="text-h4 mb-1">
            Đặt lại mật khẩu 🔒
          </h4>
          <p class="mb-0">
            Mật khẩu mới phải khác với các mật khẩu đã dùng trước đây
          </p>
        </VCardText>

        <VCardText>
          <template v-if="isInvalidLink">
            <VAlert
              type="error"
              variant="tonal"
              class="mb-6"
              role="alert"
            >
              {{ RESET_MESSAGES.invalidLink }}
            </VAlert>
            <RouterLink
              class="d-flex align-center justify-center mb-4"
              to="/forgot-password"
            >
              <span>Yêu cầu liên kết mới</span>
            </RouterLink>
          </template>
          <template v-else>
            <VAlert
              v-if="errorText"
              type="error"
              variant="tonal"
              class="mb-6"
              role="alert"
            >
              {{ errorText }}
            </VAlert>
            <VForm
              ref="refVForm"
              @submit.prevent="onSubmit"
            >
              <VRow>
                <!-- new password -->
                <VCol cols="12">
                  <AppTextField
                    v-model="form.newPassword"
                    autofocus
                    name="newPassword"
                    label="Mật khẩu mới"
                    placeholder="············"
                    :type="isPasswordVisible ? 'text' : 'password'"
                    autocomplete="new-password"
                    :rules="rules.newPassword"
                    :append-inner-icon="isPasswordVisible ? 'tabler-eye-off' : 'tabler-eye'"
                    @click:append-inner="isPasswordVisible = !isPasswordVisible"
                  />
                </VCol>

                <!-- confirm password -->
                <VCol cols="12">
                  <AppTextField
                    v-model="form.confirmPassword"
                    name="confirmPassword"
                    label="Xác nhận mật khẩu"
                    placeholder="············"
                    :type="isConfirmPasswordVisible ? 'text' : 'password'"
                    autocomplete="new-password"
                    :rules="rules.confirmPassword"
                    :append-inner-icon="isConfirmPasswordVisible ? 'tabler-eye-off' : 'tabler-eye'"
                    @click:append-inner="isConfirmPasswordVisible = !isConfirmPasswordVisible"
                  />
                </VCol>

                <VCol cols="12">
                  <VBtn
                    block
                    type="submit"
                    :loading="isSubmitting"
                    :disabled="isSubmitting"
                  >
                    Đặt mật khẩu mới
                  </VBtn>
                </VCol>
              </VRow>
            </VForm>
          </template>

          <!-- back to login -->
          <RouterLink
            class="d-flex align-center justify-center"
            to="/login"
          >
            <VIcon
              icon="tabler-chevron-left"
              size="20"
              class="me-1 flip-in-rtl"
            />
            <span>Quay lại đăng nhập</span>
          </RouterLink>
        </VCardText>
      </VCard>
    </VCol>
  </VRow>
</template>

<style lang="scss">
@use "@core/scss/template/pages/page-auth";
</style>
