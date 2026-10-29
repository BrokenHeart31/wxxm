<script setup lang="ts">
import { computed } from "vue";
import AppIcon from "./AppIcon.vue";

type Variant = "primary" | "secondary" | "ghost" | "danger" | "link";
type Size = "sm" | "md";

const props = withDefaults(
  defineProps<{
    variant?: Variant;
    size?: Size;
    type?: "button" | "submit" | "reset";
    disabled?: boolean;
    loading?: boolean;
    icon?: string;
    block?: boolean;
  }>(),
  { variant: "secondary", size: "md", type: "button", disabled: false, loading: false, block: false, icon: "" }
);

const classes = computed(() => [`btn btn--${props.variant} btn--${props.size}`, { "btn--block": props.block }]);
</script>

<template>
  <button :type="type" :class="classes" :disabled="disabled || loading" :aria-busy="loading || undefined">
    <span v-if="loading" class="btn__spinner" aria-hidden="true" />
    <AppIcon v-else-if="icon" :name="icon" :size="size === 'sm' ? 14 : 16" />
    <span class="btn__label"><slot /></span>
  </button>
</template>

<style scoped>
.btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  border: var(--border-width) solid transparent;
  border-radius: var(--radius-sm);
  font-weight: var(--weight-medium);
  line-height: 1;
  white-space: nowrap;
  text-decoration: none;
  transition: background-color var(--duration-fast) var(--ease-standard),
    border-color var(--duration-fast) var(--ease-standard), color var(--duration-fast) var(--ease-standard);
}
.btn--sm { height: 28px; padding: 0 var(--space-3); font-size: var(--text-xs); }
.btn--md { height: 36px; padding: 0 var(--space-4); font-size: var(--text-sm); }
.btn--block { width: 100%; }

.btn--primary { background: var(--color-primary); color: var(--color-text-inverse); }
.btn--primary:hover:not(:disabled) { background: var(--color-primary-hover); }
.btn--primary:active:not(:disabled) { background: var(--color-primary-active); }

.btn--secondary { background: var(--color-surface); border-color: var(--color-border-strong); color: var(--color-text); }
.btn--secondary:hover:not(:disabled) { background: var(--color-surface-sunken); }

.btn--ghost { background: transparent; color: var(--color-text-secondary); }
.btn--ghost:hover:not(:disabled) { background: var(--color-surface-sunken); color: var(--color-text); }

.btn--danger { background: var(--color-danger); color: var(--color-text-inverse); }
.btn--danger:hover:not(:disabled) { filter: brightness(0.92); }

.btn--link { background: transparent; color: var(--color-primary); padding: 0; height: auto; }
.btn--link:hover:not(:disabled) { text-decoration: underline; }

.btn:disabled { opacity: 0.5; }

.btn__spinner {
  width: 14px;
  height: 14px;
  border: 2px solid currentColor;
  border-right-color: transparent;
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}
@keyframes spin { to { transform: rotate(360deg); } }
@media (prefers-reduced-motion: reduce) {
  .btn__spinner { animation-duration: 2s; }
}
</style>
