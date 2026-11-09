<script setup lang="ts">
import { computed } from "vue";
import AppIcon from "./AppIcon.vue";

type Variant = "primary" | "secondary" | "ghost" | "danger" | "link";
type Size = "sm" | "md" | "lg";

const props = withDefaults(
  defineProps<{
    variant?: Variant;
    size?: Size;
    type?: "button" | "submit" | "reset";
    disabled?: boolean;
    loading?: boolean;
    icon?: string;
    /** 图标放在文字右侧（用于“下一步/进入”类动作）。 */
    iconRight?: boolean;
    block?: boolean;
  }>(),
  {
    variant: "secondary",
    size: "md",
    type: "button",
    disabled: false,
    loading: false,
    icon: "",
    iconRight: false,
    block: false
  }
);

const classes = computed(() => [`btn btn--${props.variant} btn--${props.size}`, { "btn--block": props.block }]);
</script>

<template>
  <button :type="type" :class="classes" :disabled="disabled || loading" :aria-busy="loading || undefined">
    <span v-if="loading" class="btn__spinner" aria-hidden="true" />
    <AppIcon v-else-if="icon && !iconRight" :name="icon" :size="size === 'sm' ? 14 : 16" />
    <span class="btn__label"><slot /></span>
    <AppIcon v-if="icon && iconRight && !loading" :name="icon" :size="size === 'sm' ? 14 : 16" class="btn__trail" />
  </button>
</template>

<style scoped>
.btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  height: var(--control-height);
  padding: 0 var(--space-5);
  border: var(--border-width) solid transparent;
  border-radius: var(--radius-md);
  font-family: var(--font-sans);
  font-size: var(--text-sm);
  font-weight: var(--weight-medium);
  line-height: 1;
  white-space: nowrap;
  text-decoration: none;
  overflow: hidden;
  transition:
    background-color var(--duration-fast) var(--ease-standard),
    border-color var(--duration-fast) var(--ease-standard),
    color var(--duration-fast) var(--ease-standard),
    box-shadow var(--duration-fast) var(--ease-standard),
    transform var(--duration-instant) var(--ease-standard);
}
.btn:active:not(:disabled) { transform: translateY(0.5px) scale(0.995); }
.btn:disabled { opacity: 0.52; cursor: not-allowed; }
.btn__trail { transition: transform var(--duration-base) var(--ease-standard); }
.btn:hover .btn__trail { transform: translateX(2px); }

.btn--sm { height: var(--control-height-sm); padding: 0 var(--space-3); font-size: var(--text-xs); }
.btn--md { height: var(--control-height); }
.btn--lg { height: var(--control-height-lg); padding: 0 var(--space-6); font-size: var(--text-base); border-radius: var(--radius-lg); }
.btn--block { width: 100%; }

/* 主按钮：实色保证对比度，顶部高光 + 玉色外发光给材质感 */
.btn--primary {
  background: var(--color-primary);
  color: var(--color-primary-contrast);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.18),
    0 1px 2px rgba(4, 40, 34, 0.28),
    0 10px 24px -14px rgba(8, 128, 109, 0.9);
}
.btn--primary::after {
  content: "";
  position: absolute;
  inset: 0;
  background: var(--gradient-sheen);
  transform: translateX(-130%);
  transition: transform 620ms var(--ease-emphasized);
  pointer-events: none;
}
.btn--primary:hover:not(:disabled) { background: var(--color-primary-hover); }
.btn--primary:hover:not(:disabled)::after { transform: translateX(130%); }
.btn--primary:active:not(:disabled) { background: var(--color-primary-active); }

.btn--secondary {
  background: var(--color-surface);
  border-color: var(--color-border-strong);
  color: var(--color-text);
  box-shadow: var(--shadow-xs);
}
.btn--secondary:hover:not(:disabled) {
  background: var(--color-surface-sunken);
  border-color: var(--paper-400);
  box-shadow: var(--shadow-sm);
}

.btn--ghost { background: transparent; color: var(--color-text-secondary); }
.btn--ghost:hover:not(:disabled) { background: var(--color-surface-sunken); color: var(--color-text); }

.btn--danger {
  background: var(--color-danger);
  color: #fff;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.14), 0 10px 22px -14px rgba(176, 42, 32, 0.9);
}
.btn--danger:hover:not(:disabled) { background: #97231a; }

.btn--link {
  height: auto;
  padding: 0;
  border-radius: 0;
  color: var(--color-primary);
  overflow: visible;
}
.btn--link:hover:not(:disabled) { color: var(--color-primary-hover); text-decoration: underline; }

.btn__spinner {
  width: 14px;
  height: 14px;
  border: 2px solid currentColor;
  border-right-color: transparent;
  border-radius: 50%;
  animation: btn-spin 620ms linear infinite;
  flex: 0 0 auto;
}
@keyframes btn-spin { to { transform: rotate(360deg); } }

@media (prefers-reduced-motion: reduce) {
  .btn--primary::after { display: none; }
  .btn__spinner { animation-duration: 1.4s; }
}
</style>
