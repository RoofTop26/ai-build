<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
</script>

<template>
  <div>
    <VCard
      class="mb-6"
      title="Bảng điều khiển"
    >
      <VCardText>
        Xin chào, <strong>{{ auth.user?.username }}</strong>. Bạn đã đăng nhập vào trang quản trị.
      </VCardText>
    </VCard>
  </div>
</template>
