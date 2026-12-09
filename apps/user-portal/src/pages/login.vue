<script setup lang="ts">
import type { VForm } from 'vuetify/components/VForm'
import { useGenerateImageVariant } from '@core/composable/useGenerateImageVariant'
import authV2LoginIllustrationBorderedDark from '@images/pages/auth-v2-login-illustration-bordered-dark.png'
import authV2LoginIllustrationBorderedLight from '@images/pages/auth-v2-login-illustration-bordered-light.png'
import authV2LoginIllustrationDark from '@images/pages/auth-v2-login-illustration-dark.png'
import authV2LoginIllustrationLight from '@images/pages/auth-v2-login-illustration-light.png'
import authV2MaskDark from '@images/pages/misc-mask-dark.png'
import authV2MaskLight from '@images/pages/misc-mask-light.png'
import { VNodeRenderer } from '@layouts/components/VNodeRenderer'
import { themeConfig } from '@themeConfig'
import { safeRedirect } from '@/plugins/1.router/guards'
import { LOGIN_MESSAGES, LoginError, useAuthStore } from '@/stores/auth'
import { RESET_MESSAGES } from '@/utils/passwordReset'

definePage({
  meta: {
    layout: 'blank',
    public: true,
  },
})

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const refVForm = ref<VForm>()
const form = ref({ username: '', password: '' })
const isPasswordVisible = ref(false)
const isSubmitting = ref(false)

const NOTICES = {
  denied: 'Bạn không có quyền truy cập. Vui lòng đăng nhập bằng tài khoản người dùng',
  expired: 'Phiên đăng nhập đã kết thúc, vui lòng đăng nhập lại',
} as const

const errorMessage = ref<string | null>(
  route.query.denied ? NOTICES.denied : route.query.expired ? NOTICES.expired : null,
)

const rules = {
  username: [(v: string) => !!v?.trim() || 'Vui lòng nhập tên đăng nhập'],
  password: [(v: string) => !!v || 'Vui lòng nhập mật khẩu'],
}

// US2: after a 429 the form stays locked until Retry-After elapses; the message counts down in minutes.
const lockedUntil = ref<number | null>(null)
const now = ref(Date.now())
let lockTicker: ReturnType<typeof setInterval> | undefined

const isLocked = computed(() => lockedUntil.value !== null && now.value < lockedUntil.value)

const lockMessage = computed(() => isLocked.value
  ? LOGIN_MESSAGES.locked(Math.ceil((lockedUntil.value! - now.value) / 60_000))
  : null)

function stopLock() {
  clearInterval(lockTicker)
  lockTicker = undefined
  lockedUntil.value = null
}

function startLock(seconds: number) {
  stopLock()
  now.value = Date.now()
  lockedUntil.value = now.value + seconds * 1000
  lockTicker = setInterval(() => {
    now.value = Date.now()
    if (!isLocked.value)
      stopLock()
  }, 1000)
}

onBeforeUnmount(stopLock)

const successMessage = route.query.reset ? RESET_MESSAGES.success : null

const alertMessage = computed(() => lockMessage.value ?? errorMessage.value)

async function onSubmit() {
  // FR-002: one user action sends one request; nothing is sent while locked (FR-005)
  if (isSubmitting.value || isLocked.value)
    return

  const validation = await refVForm.value?.validate()
  if (!validation?.valid)
    return

  isSubmitting.value = true
  errorMessage.value = null
  try {
    await auth.login(form.value.username.trim(), form.value.password)
    await router.replace(safeRedirect(route.query.to))
  }
  catch (error) {
    if (error instanceof LoginError && error.kind === 'locked' && error.retryAfterSeconds)
      startLock(error.retryAfterSeconds)
    else
      errorMessage.value = error instanceof LoginError ? error.message : LOGIN_MESSAGES.unavailable
  }
  finally {
    isSubmitting.value = false
  }
}

const authThemeImg = useGenerateImageVariant(
  authV2LoginIllustrationLight,
  authV2LoginIllustrationDark,
  authV2LoginIllustrationBorderedLight,
  authV2LoginIllustrationBorderedDark,
  true)

const authThemeMask = useGenerateImageVariant(authV2MaskLight, authV2MaskDark)
</script>

<template>
  <a href="javascript:void(0)">
    <div class="auth-logo d-flex align-center gap-x-3">
      <VNodeRenderer :nodes="themeConfig.app.logo" />
      <h1 class="auth-title">
        {{ themeConfig.app.title }}
      </h1>
    </div>
  </a>

  <VRow
    no-gutters
    class="auth-wrapper bg-surface"
  >
    <VCol
      md="8"
      class="d-none d-md-flex"
    >
      <div class="position-relative bg-background w-100 me-0">
        <div
          class="d-flex align-center justify-center w-100 h-100"
          style="padding-inline: 6.25rem;"
        >
          <VImg
            max-width="613"
            :src="authThemeImg"
            class="auth-illustration mt-16 mb-2"
          />
        </div>

        <img
          class="auth-footer-mask flip-in-rtl"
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
      class="auth-card-v2 d-flex align-center justify-center"
    >
      <VCard
        flat
        :max-width="500"
        class="mt-12 mt-sm-0 pa-6"
      >
        <VCardText>
          <h4 class="text-h4 mb-1">
            Đăng nhập
          </h4>
          <p class="mb-0">
            Chào mừng bạn quay lại! Vui lòng đăng nhập vào tài khoản của bạn
          </p>
        </VCardText>
        <VCardText>
          <VAlert
            v-if="successMessage && !alertMessage"
            type="success"
            variant="tonal"
            class="mb-6"
            role="status"
          >
            {{ successMessage }}
          </VAlert>
          <VAlert
            v-if="alertMessage"
            type="error"
            variant="tonal"
            class="mb-6"
            role="alert"
          >
            {{ alertMessage }}
          </VAlert>
          <VForm
            ref="refVForm"
            @submit.prevent="onSubmit"
          >
            <VRow>
              <!-- username -->
              <VCol cols="12">
                <AppTextField
                  v-model="form.username"
                  autofocus
                  name="username"
                  label="Tên đăng nhập"
                  placeholder="Tên đăng nhập của bạn"
                  autocomplete="username"
                  :rules="rules.username"
                />
              </VCol>

              <!-- password -->
              <VCol cols="12">
                <AppTextField
                  v-model="form.password"
                  name="password"
                  label="Mật khẩu"
                  placeholder="············"
                  :type="isPasswordVisible ? 'text' : 'password'"
                  autocomplete="current-password"
                  :rules="rules.password"
                  :append-inner-icon="isPasswordVisible ? 'tabler-eye-off' : 'tabler-eye'"
                  @click:append-inner="isPasswordVisible = !isPasswordVisible"
                />

                <div class="d-flex align-center justify-end my-6">
                  <RouterLink
                    class="text-primary"
                    to="/forgot-password"
                  >
                    Quên mật khẩu?
                  </RouterLink>
                </div>

                <VBtn
                  block
                  type="submit"
                  :loading="isSubmitting"
                  :disabled="isSubmitting || isLocked"
                >
                  Đăng nhập
                </VBtn>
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
