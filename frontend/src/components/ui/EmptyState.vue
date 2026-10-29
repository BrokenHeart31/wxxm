<script setup lang="ts">
import AppIcon from "./AppIcon.vue";

withDefaults(
  defineProps<{
    title: string;
    description?: string;
    icon?: string;
  }>(),
  { description: "", icon: "info" }
);
</script>

<template>
  <div class="empty">
    <span class="empty__icon" aria-hidden="true"><AppIcon :name="icon" :size="22" /></span>
    <h3 class="empty__title">{{ title }}</h3>
    <p class="empty__description">{{ description }}</p>
    <div v-if="$slots.default" class="empty__action"><slot /></div>
  </div>
</template>

<style scoped>
.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  padding: var(--space-10) var(--space-6);
  text-align: center;
}
.empty__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px; height: 44px;
  margin-bottom: var(--space-2);
  border-radius: 50%;
  background: var(--color-surface-sunken);
  color: var(--color-text-tertiary);
}
.empty__title { font-size: var(--text-md); }
.empty__description { max-width: 56ch; color: var(--color-text-tertiary); font-size: var(--text-sm); }
.empty__action { margin-top: var(--space-3); }
</style>
