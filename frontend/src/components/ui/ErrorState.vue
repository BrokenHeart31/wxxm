<script setup lang="ts">
import AppButton from "./AppButton.vue";
import AppIcon from "./AppIcon.vue";

withDefaults(
  defineProps<{
    title?: string;
    message: string;
    retryable?: boolean;
  }>(),
  { title: "加载失败", retryable: true }
);
defineEmits<{ retry: [] }>();
</script>

<template>
  <div class="error-state" role="alert">
    <span class="error-state__icon" aria-hidden="true"><AppIcon name="alert" :size="20" /></span>
    <h3 class="error-state__title">{{ title }}</h3>
    <p class="error-state__message">{{ message }}</p>
    <AppButton v-if="retryable" variant="secondary" size="sm" icon="refresh" @click="$emit('retry')">重试</AppButton>
  </div>
</template>

<style scoped>
.error-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  padding: var(--space-10) var(--space-6);
  text-align: center;
}
.error-state__icon {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  margin-bottom: var(--space-2);
  border-radius: 50%;
  background: var(--color-danger-soft);
  border: 1px solid var(--color-danger-border);
  color: var(--color-danger);
}
.error-state__title { font-size: var(--text-md); }
.error-state__message { max-width: 64ch; color: var(--color-text-secondary); font-size: var(--text-sm); margin-bottom: var(--space-2); }
</style>
