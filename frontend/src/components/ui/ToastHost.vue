<script setup lang="ts">
import { storeToRefs } from "pinia";
import { useUiStore } from "@/stores/ui";
import AppIcon from "./AppIcon.vue";

const ui = useUiStore();
const { toasts } = storeToRefs(ui);

const iconByTone = {
  success: "check",
  danger: "alert",
  warning: "alert",
  info: "info"
} as const;
</script>

<template>
  <Teleport to="body">
    <ol class="toasts" aria-live="polite" aria-relevant="additions">
      <TransitionGroup name="toast">
        <li v-for="toast in toasts" :key="toast.id" class="toast" :class="`toast--${toast.tone}`">
          <span class="toast__icon" aria-hidden="true"><AppIcon :name="iconByTone[toast.tone]" :size="16" /></span>
          <div class="toast__body">
            <p class="toast__title">{{ toast.title }}</p>
            <p v-if="toast.message" class="toast__message">{{ toast.message }}</p>
          </div>
          <button type="button" class="toast__close" aria-label="关闭提示" @click="ui.dismissToast(toast.id)">
            <AppIcon name="x" :size="14" />
          </button>
        </li>
      </TransitionGroup>
    </ol>
  </Teleport>
</template>

<style scoped>
.toasts {
  position: fixed;
  right: var(--space-6);
  bottom: var(--space-6);
  z-index: var(--z-toast);
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  width: min(380px, calc(100vw - 32px));
}
.toast {
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  padding: var(--space-4) var(--space-5);
  background: var(--color-surface);
  border: var(--border-default);
  border-left: 3px solid var(--color-neutral);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-md);
}
.toast--success { border-left-color: var(--color-success); }
.toast--danger { border-left-color: var(--color-danger); }
.toast--warning { border-left-color: var(--color-warning); }
.toast--info { border-left-color: var(--color-info); }
.toast__icon { color: var(--color-text-tertiary); margin-top: 1px; }
.toast--success .toast__icon { color: var(--color-success); }
.toast--danger .toast__icon { color: var(--color-danger); }
.toast--warning .toast__icon { color: var(--color-warning); }
.toast--info .toast__icon { color: var(--color-info); }
.toast__body { flex: 1; min-width: 0; }
.toast__title { font-size: var(--text-sm); font-weight: var(--weight-medium); }
.toast__message { margin-top: var(--space-1); color: var(--color-text-tertiary); font-size: var(--text-xs); }
.toast__close { border: none; background: transparent; color: var(--color-text-tertiary); padding: var(--space-1); border-radius: var(--radius-xs); }
.toast__close:hover { background: var(--color-surface-sunken); color: var(--color-text); }
.toast-enter-active, .toast-leave-active { transition: opacity var(--duration-base) var(--ease-standard), transform var(--duration-base) var(--ease-standard); }
.toast-enter-from, .toast-leave-to { opacity: 0; transform: translateY(8px); }
</style>
