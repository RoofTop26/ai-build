<script setup lang="ts">
import type { VForm } from 'vuetify/components/VForm'
import { useGenerateImageVariant } from '@core/composable/useGenerateImageVariant'
import authV2ForgotPasswordIllustrationDark from '@images/pages/auth-v2-forgot-password-illustration-dark.png'
import authV2ForgotPasswordIllustrationLight from '@images/pages/auth-v2-forgot-password-illustration-light.png'
import authV2MaskDark from '@images/pages/misc-mask-dark.png'
import authV2MaskLight from '@images/pages/misc-mask-light.png'
import { VNodeRenderer } from '@layouts/components/VNodeRenderer'
import { themeConfig } from '@themeConfig'
import { PasswordResetError, RESET_MESSAGES, requestPasswordReset } from '@/utils/passwordReset'

definePage({
  meta: {
    layout: 'blank',
    public: true,
  },
})

const RESEND_DELAY_MS = 60_000

const refVForm = ref<VForm>()
const email = ref('')
const isSubmitting = ref(false)
const isCoolingDown = ref(false)
const alert = ref<{ type: 'success' | 'error'; text: string } | null>(null)

let cooldownTimer: ReturnType<typeof setTimeout> | undefined

const rules = {
  email: [
    (v: string) => !!v?.trim() || 'Vui lòng nhập email',
    (v: string) => /^[^\s@]+@[^\s@][^\s.@]*\.[^\s@]+$/.test(v.trim()) || 'Email không hợp lệ',
  ],
}

onBeforeUnmount(() => clearTimeout(cooldownTimer))

async function onSubmit() {
  // One click sends one request; nothing is sent while pending or during the 60 s cool-down.
  if (isSubmitting.value || isCoolingDown.value)
    return

  const validation = await refVForm.value?.validate()
  if (!validation?.valid)
    return

  isSubmitting.value = true
  alert.value = null
  try {
    await requestPasswordReset(email.value.trim())
    alert.value = { type: 'success', text: RESET_MESSAGES.sent }
    isCoolingDown.value = true
    cooldownTimer = setTimeout(() => {
      isCoolingDown.value = false
    }, RESEND_DELAY_MS)
  }
  catch (error) {
    alert.value = {
      type: 'error',
      text: error instanceof PasswordResetError ? error.message : RESET_MESSAGES.unavailable,
    }
  }
  finally {
    isSubmitting.value = false
  }
}

const authThemeImg = useGenerateImageVariant(authV2ForgotPasswordIllustrationLight, authV2ForgotPasswordIllustrationDark)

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
            max-width="468"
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
        class="mt-12 mt-sm-0 pa-4"
      >
        <VCardText>
          <h4 class="text-h4 mb-1">
            Quên mật khẩu? 🔒
          </h4>
          <p class="mb-0">
            Nhập email của bạn, chúng tôi sẽ gửi hướng dẫn đặt lại mật khẩu
          </p>
        </VCardText>

        <VCardText>
          <VAlert
            v-if="alert"
            :type="alert.type"
            variant="tonal"
            class="mb-6"
            role="alert"
          >
            {{ alert.text }}
          </VAlert>
          <VForm
            ref="refVForm"
            @submit.prevent="onSubmit"
          >
            <VRow>
              <!-- email -->
              <VCol cols="12">
                <AppTextField
                  v-model="email"
                  autofocus
                  name="email"
                  label="Email"
                  type="email"
                  placeholder="johndoe@email.com"
                  autocomplete="email"
                  :rules="rules.email"
                />
              </VCol>

              <!-- Reset link -->
              <VCol cols="12">
                <VBtn
                  block
                  type="submit"
                  :loading="isSubmitting"
                  :disabled="isSubmitting || isCoolingDown"
                >
                  Gửi liên kết đặt lại
                </VBtn>
              </VCol>

              <!-- back to login -->
              <VCol cols="12">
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
              </VCol>
            </VRow>
          </VForm>
        </VCardText>
      </VCard>
    </VCol>
  </VRow>
</template>

<style lang="scss">
@use "@core/scss/template/pages/page-auth";
</style>
