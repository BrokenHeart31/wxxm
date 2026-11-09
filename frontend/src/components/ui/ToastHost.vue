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
          <span class="toast__icon" aria-hidden="true"><AppIcon :name="iconByTone[toast.tone]" :size="14" /></span>
          <div class="toast__body">
            <p class="toast__title">{{ toast.title }}</p>
            <p v-if="toast.message" class="toast__message">{{ toast.message }}</p>
          </div>
          <button type="button" class="toast__close" aria-label="关闭提示" @click="ui.dismissToast(toast.id)">
            <AppIcon name="x" :size="13" />
          </button>
          <span class="toast__timer" aria-hidden="true" />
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
  gap: 10px;
  width: min(384px, calc(100vw - 32px));
  margin: 0;
  padding: 0;
  list-style: none;
}
.toast {
  position: relative;
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  padding: 13px var(--space-4) 14px;
  background: var(--color-surface);
  border: var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  overflow: hidden;
}
.toast::before {
  content: "";
  position: absolute;
  left: 0; top: 0; bottom: 0;
  width: 2px;
  background: var(--color-neutral);
}
.toast--success::before { background: var(--color-success); }
.toast--danger::before { background: var(--color-danger); }
.toast--warning::before { background: var(--color-warning); }
.toast--info::before { background: var(--color-info); }

.toast__icon {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  flex: 0 0 auto;
  margin-top: 1px;
  background: var(--color-neutral-soft);
  color: var(--color-neutral);
}
.toast--success .toast__icon { background: var(--color-success-soft); color: var(--color-success); }
.toast--danger .toast__icon { background: var(--color-danger-soft); color: var(--color-danger); }
.toast--warning .toast__icon { background: var(--color-warning-soft); color: var(--color-warning); }
.toast--info .toast__icon { background: var(--color-info-soft); color: var(--color-info); }

.toast__body { flex: 1; min-width: 0; }
.toast__title { font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-text); }
.toast__message { margin-top: 3px; color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.45; }
.toast__close {
  border: none;
  background: transparent;
  color: var(--color-text-tertiary);
  padding: 3px;
  border-radius: var(--radius-xs);
  line-height: 0;
}
.toast__close:hover { background: var(--color-surface-sunken); color: var(--color-text); }

/* 自动消失的进度感：只做视觉暗示，不承担计时（计时仍在 store） */
.toast__timer {
  position: absolute;
  left: 0; bottom: 0;
  height: 1px;
  width: 100%;
  background: currentColor;
  opacity: 0.16;
  transform-origin: left;
  animation: toast-timer 4.6s linear forwards;
}
@keyframes toast-timer { from { transform: scaleX(1); } to { transform: scaleX(0); } }

.toast-enter-active { transition: opacity var(--duration-base) var(--ease-entrance), transform var(--duration-base) var(--ease-entrance); }
.toast-leave-active { transition: opacity var(--duration-fast) var(--ease-exit), transform var(--duration-fast) var(--ease-exit); }
.toast-enter-from { opacity: 0; transform: translateY(10px) scale(0.985); }
.toast-leave-to { opacity: 0; transform: translateX(12px); }
@media (prefers-reduced-motion: reduce) {
  .toast__timer { animation: none; }
}
</style>
