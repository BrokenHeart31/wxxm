<script setup lang="ts">
import AppIcon from "./AppIcon.vue";

withDefaults(
  defineProps<{
    label: string;
    value: string | number;
    hint?: string;
    /** 单位后缀：小字号渲染，避免"2 天"把数字撑得比同排其它指标宽。 */
    unit?: string;
    icon?: string;
    tone?: "neutral" | "primary" | "warning" | "danger" | "success" | "info";
    /** 紧凑版：用于"一屏内并排 6 个"的场景（高度固定，避免数据到达时跳变）。 */
    compact?: boolean;
  }>(),
  { hint: "", unit: "", icon: "", tone: "neutral", compact: false }
);
</script>

<template>
  <article class="stat" :class="[`stat--${tone}`, { 'stat--compact': compact }]">
    <span class="stat__rail" aria-hidden="true" />
    <div class="stat__head">
      <span class="stat__label">{{ label }}</span>
      <span v-if="icon" class="stat__icon" aria-hidden="true"><AppIcon :name="icon" :size="15" /></span>
    </div>
    <p class="stat__value">
      <span class="stat__num">{{ value }}</span>
      <span v-if="unit" class="stat__unit">{{ unit }}</span>
    </p>
    <p v-if="hint" class="stat__hint">{{ hint }}</p>
    <slot />
  </article>
</template>

<style scoped>
.stat {
  --stat-tone: var(--color-primary);
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: var(--space-5) var(--space-5) var(--space-4);
  background: var(--bento-surface);
  border: var(--border-default);
  border-radius: var(--bento-radius);
  box-shadow: var(--bento-shadow);
  overflow: hidden;
  transition: transform var(--duration-base) var(--ease-standard),
    box-shadow var(--duration-base) var(--ease-standard),
    border-color var(--duration-base) var(--ease-standard);
}
.stat:hover {
  transform: translateY(-1px);
  box-shadow: var(--bento-shadow-hover);
  border-color: var(--color-border-strong);
}
/* 顶部细轨：以状态色标出"这一格属于哪类指标"，比整张卡片染色更克制 */
.stat__rail {
  position: absolute;
  left: var(--space-5);
  top: 0;
  width: 34px;
  height: 2px;
  border-radius: 0 0 2px 2px;
  background: var(--stat-tone);
  opacity: 0.85;
  transition: width var(--duration-slow) var(--ease-emphasized);
}
.stat:hover .stat__rail { width: 56px; }

.stat--primary { --stat-tone: var(--color-primary); }
.stat--warning { --stat-tone: var(--color-warning); }
.stat--danger { --stat-tone: var(--color-danger); }
.stat--success { --stat-tone: var(--color-success); }
.stat--info { --stat-tone: var(--color-info); }
.stat--neutral { --stat-tone: var(--color-border-strong); }

.stat__head { display: flex; align-items: center; justify-content: space-between; gap: var(--space-3); }
.stat__label {
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
  font-weight: var(--weight-medium);
  letter-spacing: 0.01em;
}
.stat__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
  color: var(--color-text-tertiary);
}
.stat__value {
  margin-top: var(--space-2);
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  color: var(--color-text);
}
.stat__num {
  font-family: var(--font-display);
  font-size: 30px;
  line-height: 1.05;
  font-weight: var(--weight-semibold);
  letter-spacing: -0.03em;
  font-variant-numeric: tabular-nums;
}
.stat__unit {
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
  font-weight: var(--weight-medium);
  letter-spacing: 0;
}
.stat__hint {
  margin-top: var(--space-2);
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
  line-height: 1.45;
}
.stat--compact { padding: var(--space-4); }
.stat--compact .stat__num { font-size: 24px; }
.stat--compact .stat__unit {
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
  font-weight: var(--weight-medium);
  letter-spacing: 0;
}
.stat__hint { margin-top: var(--space-1); }
</style>
