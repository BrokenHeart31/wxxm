<script setup lang="ts">
import type { Tone } from "@/utils/orderStatus";

withDefaults(
  defineProps<{
    label: string;
    tone?: Tone;
    dot?: boolean;
  }>(),
  { tone: "neutral", dot: true }
);
</script>

<template>
  <span class="badge" :class="`badge--${tone}`">
    <span v-if="dot" class="dot" aria-hidden="true" />
    <span>{{ label }}</span>
  </span>
</template>

<style scoped>
.badge {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2);
  padding: 2px var(--space-3);
  border: var(--border-width) solid transparent;
  border-radius: var(--radius-pill);
  font-size: var(--text-xs);
  font-weight: var(--weight-medium);
  line-height: 18px;
  white-space: nowrap;
}
.badge--neutral { background: var(--color-neutral-soft); border-color: var(--color-neutral-border); color: var(--color-neutral); }
.badge--info { background: var(--color-info-soft); border-color: var(--color-info-border); color: var(--color-info); }
.badge--primary { background: var(--color-primary-soft); border-color: var(--color-primary-soft-border); color: var(--color-primary); }
.badge--warning { background: var(--color-warning-soft); border-color: var(--color-warning-border); color: var(--color-warning); }
.badge--success { background: var(--color-success-soft); border-color: var(--color-success-border); color: var(--color-success); }
.badge--danger { background: var(--color-danger-soft); border-color: var(--color-danger-border); color: var(--color-danger); }
</style>
