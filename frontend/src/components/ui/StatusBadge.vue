<script setup lang="ts">
import type { Tone } from "@/utils/orderStatus";

withDefaults(
  defineProps<{
    label: string;
    tone?: Tone;
    dot?: boolean;
    /** 大号：详情页标题旁使用。 */
    size?: "sm" | "md";
  }>(),
  { tone: "neutral", dot: true, size: "sm" }
);
</script>

<template>
  <span class="badge" :class="[`badge--${tone}`, `badge--${size}`]">
    <span v-if="dot" class="dot" aria-hidden="true" />
    <span>{{ label }}</span>
  </span>
</template>

<style scoped>
.badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid transparent;
  border-radius: var(--radius-pill);
  font-weight: var(--weight-medium);
  line-height: 1;
  white-space: nowrap;
}
.badge--sm { padding: 4px 9px 4px 8px; font-size: var(--text-xs); }
.badge--md { padding: 6px 12px 6px 10px; font-size: var(--text-sm); }
.badge .dot { width: 6px; height: 6px; box-shadow: 0 0 0 2px color-mix(in srgb, currentColor 18%, transparent); }

.badge--neutral { background: var(--color-neutral-soft); border-color: var(--color-neutral-border); color: var(--color-neutral); }
.badge--info { background: var(--color-info-soft); border-color: var(--color-info-border); color: var(--color-info); }
.badge--primary { background: var(--color-primary-soft); border-color: var(--color-primary-soft-border); color: var(--color-primary); }
.badge--warning { background: var(--color-warning-soft); border-color: var(--color-warning-border); color: var(--color-warning-strong); }
.badge--success { background: var(--color-success-soft); border-color: var(--color-success-border); color: var(--color-success); }
.badge--danger { background: var(--color-danger-soft); border-color: var(--color-danger-border); color: var(--color-danger); }
</style>
