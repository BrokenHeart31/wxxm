<script setup lang="ts">
withDefaults(
  defineProps<{
    rows?: number;
    variant?: "table" | "cards" | "detail";
  }>(),
  { rows: 6, variant: "table" }
);
</script>

<template>
  <div class="loading" :class="`loading--${variant}`" role="status" aria-live="polite" aria-label="正在加载">
    <template v-if="variant === 'cards'">
      <div v-for="index in rows" :key="index" class="loading__card">
        <span class="skeleton skeleton--text" style="width: 42%" />
        <span class="skeleton skeleton--title" style="width: 64%; height: 28px" />
        <span class="skeleton skeleton--text" style="width: 78%" />
      </div>
    </template>
    <template v-else-if="variant === 'detail'">
      <div class="loading__detail-head">
        <span class="skeleton" style="width: 42px; height: 42px; border-radius: 50%" />
        <span class="skeleton skeleton--title" style="width: 38%" />
      </div>
      <span v-for="index in rows" :key="index" class="skeleton skeleton--text" :style="{ width: `${92 - index * 6}%` }" />
    </template>
    <template v-else>
      <div v-for="index in rows" :key="index" class="loading__row">
        <span class="skeleton skeleton--text" style="width: 18%" />
        <span class="skeleton skeleton--text" style="width: 26%" />
        <span class="skeleton skeleton--text" style="width: 22%" />
        <span class="skeleton skeleton--text" style="width: 12%" />
      </div>
    </template>
    <span class="visually-hidden">正在加载数据</span>
  </div>
</template>

<style scoped>
.loading { display: flex; flex-direction: column; gap: var(--space-3); padding: var(--space-5) var(--space-5); }
.loading--cards { display: grid; grid-template-columns: repeat(auto-fit, minmax(190px, 1fr)); gap: var(--space-4); }
.loading__card {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: var(--space-4);
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
}
.loading__row {
  display: grid;
  grid-template-columns: 1.2fr 1.6fr 1.2fr 0.6fr;
  align-items: center;
  gap: var(--space-4);
  height: var(--table-row-height);
  border-bottom: 1px solid var(--color-border-subtle);
}
.loading__row:last-child { border-bottom: none; }
.loading__detail-head { display: flex; align-items: center; gap: var(--space-3); margin-bottom: var(--space-2); }

@media (max-width: 720px) {
  .loading__row { grid-template-columns: 1fr 1fr; height: 44px; }
  .loading__row span:nth-child(n + 3) { display: none; }
}
</style>
