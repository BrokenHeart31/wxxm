<script setup lang="ts">
withDefaults(
  defineProps<{
    label?: string;
    busy?: boolean;
  }>(),
  { label: "筛选", busy: false }
);
defineEmits<{ submit: [] }>();
</script>

<template>
  <form class="filter-bar" role="search" :aria-label="label" @submit.prevent="$emit('submit')">
    <div class="filter-bar__fields">
      <slot />
    </div>
    <div class="filter-bar__actions">
      <slot name="actions" />
    </div>
    <span v-if="busy" class="filter-bar__busy" aria-hidden="true">
      <span class="spinner" />
    </span>
  </form>
</template>

<style scoped>
.filter-bar {
  position: relative;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-5);
  padding: var(--space-5);
  background: var(--color-surface);
  border: var(--border-default);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xs);
  flex-wrap: wrap;
}
.filter-bar__fields {
  display: flex;
  align-items: flex-end;
  gap: var(--space-4);
  flex-wrap: wrap;
  flex: 1 1 auto;
  min-width: 0;
}
.filter-bar__fields > :deep(*) { min-width: 150px; }
.filter-bar__actions { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
.filter-bar__busy {
  position: absolute;
  top: var(--space-3);
  right: var(--space-3);
  display: inline-flex;
  color: var(--color-primary);
}
.filter-bar__busy .spinner { width: 12px; height: 12px; border-width: 1.5px; }
</style>
