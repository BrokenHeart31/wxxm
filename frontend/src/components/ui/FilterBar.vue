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
  </form>
</template>

<style scoped>
.filter-bar {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-5);
  padding: var(--space-5) var(--space-6);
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
.filter-bar__actions { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
</style>
