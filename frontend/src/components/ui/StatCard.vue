<script setup lang="ts">
import AppIcon from "./AppIcon.vue";

withDefaults(
  defineProps<{
    label: string;
    value: string | number;
    hint?: string;
    icon?: string;
    tone?: "neutral" | "primary" | "warning" | "danger" | "success";
    /** 紧凑版：用于"一屏内并排 6 个"的场景（高度固定，避免数据到达时跳变）。 */
    compact?: boolean;
  }>(),
  { hint: "", icon: "", tone: "neutral", compact: false }
);
</script>

<template>
  <article class="stat" :class="[`stat--${tone}`, { 'stat--compact': compact }]">
    <div class="stat__head">
      <span class="stat__label">{{ label }}</span>
      <span v-if="icon" class="stat__icon" aria-hidden="true"><AppIcon :name="icon" :size="16" /></span>
    </div>
    <p class="stat__value mono">{{ value }}</p>
    <p v-if="hint" class="stat__hint">{{ hint }}</p>
    <slot />
  </article>
</template>

<style scoped>
.stat {
  position: relative;
  padding: var(--space-5) var(--space-6);
  background: var(--color-surface);
  border: var(--border-default);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xs);
  min-width: 0;
}
.stat::before {
  content: "";
  position: absolute;
  left: 0; top: 50%;
  width: 3px; height: 32px;
  transform: translateY(-50%);
  border-radius: 0 var(--radius-xs) var(--radius-xs) 0;
  background: var(--color-border-strong);
}
.stat--primary::before { background: var(--color-primary); }
.stat--warning::before { background: var(--color-warning); }
.stat--danger::before { background: var(--color-danger); }
.stat--success::before { background: var(--color-success); }
.stat__head { display: flex; align-items: center; justify-content: space-between; gap: var(--space-3); }
.stat__label { color: var(--color-text-secondary); font-size: var(--text-sm); }
.stat__icon { color: var(--color-text-tertiary); display: inline-flex; }
.stat__value {
  margin-top: var(--space-2);
  font-size: var(--text-2xl);
  font-weight: var(--weight-semibold);
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
}
.stat__hint { margin-top: var(--space-1); color: var(--color-text-tertiary); font-size: var(--text-xs); }
/* 紧凑版：固定最小高度，指标到达前后不改变行高（T-P311 CLS 治理的一部分） */
.stat--compact { display: flex; flex-direction: column; justify-content: center; min-height: 76px; padding: var(--space-3) var(--space-4); border-radius: var(--radius-md); }
.stat--compact .stat__label { font-size: var(--text-xs); }
.stat--compact .stat__value { margin-top: 2px; font-size: var(--text-xl); }
.stat--compact .stat__hint { margin-top: 0; font-size: 10px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.stat--compact::before { height: 24px; }
</style>
