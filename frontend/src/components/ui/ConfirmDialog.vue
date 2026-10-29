<script setup lang="ts">
import AppButton from "./AppButton.vue";
import AppModal from "./AppModal.vue";

withDefaults(
  defineProps<{
    open: boolean;
    title: string;
    message: string;
    confirmLabel?: string;
    cancelLabel?: string;
    tone?: "danger" | "primary";
    loading?: boolean;
  }>(),
  { confirmLabel: "确认", cancelLabel: "取消", tone: "danger", loading: false }
);
const emit = defineEmits<{ confirm: []; cancel: [] }>();
</script>

<template>
  <AppModal :open="open" :title="title" size="sm" :close-on-backdrop="!loading" @close="emit('cancel')">
    <p class="confirm-message">{{ message }}</p>
    <template #footer>
      <AppButton variant="secondary" :disabled="loading" @click="emit('cancel')">{{ cancelLabel }}</AppButton>
      <AppButton :variant="tone" :loading="loading" @click="emit('confirm')">{{ confirmLabel }}</AppButton>
    </template>
  </AppModal>
</template>

<style scoped>
.confirm-message { color: var(--color-text-secondary); font-size: var(--text-sm); line-height: var(--leading-normal); white-space: pre-line; }
</style>
