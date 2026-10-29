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
      <div v-for="index in rows" :key="index" class="skeleton skeleton--card" />
    </template>
    <template v-else-if="variant === 'detail'">
      <div class="skeleton skeleton--title" />
      <div v-for="index in rows" :key="index" class="skeleton skeleton--line" />
    </template>
    <template v-else>
      <div v-for="index in rows" :key="index" class="skeleton skeleton--row" />
    </template>
    <span class="visually-hidden">正在加载数据</span>
  </div>
</template>

<style scoped>
.loading { display: flex; flex-direction: column; gap: var(--space-3); padding: var(--space-5) var(--space-6); }
.loading--cards { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); }
.skeleton {
  border-radius: var(--radius-sm);
  background: linear-gradient(90deg, var(--color-surface-sunken) 25%, var(--color-bg-subtle) 37%, var(--color-surface-sunken) 63%);
  background-size: 400% 100%;
  animation: shimmer 1.4s ease infinite;
}
.skeleton--row { height: var(--table-row-height); }
.skeleton--card { height: 104px; }
.skeleton--title { height: 28px; width: 40%; }
.skeleton--line { height: 14px; }
@keyframes shimmer { 0% { background-position: 100% 50%; } 100% { background-position: 0 50%; } }
@media (prefers-reduced-motion: reduce) {
  .skeleton { animation: none; }
}
</style>
