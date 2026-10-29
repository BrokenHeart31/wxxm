<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, useId, watch } from "vue";
import AppButton from "./AppButton.vue";
import { lockBodyScroll, unlockBodyScroll } from "@/utils/scrollLock";

const props = withDefaults(
  defineProps<{
    open: boolean;
    title: string;
    description?: string;
    size?: "sm" | "md" | "lg";
    closeOnBackdrop?: boolean;
  }>(),
  { description: "", size: "md", closeOnBackdrop: true }
);

const emit = defineEmits<{ close: [] }>();
const titleId = useId();
const descriptionId = useId();
const dialogRef = ref<HTMLElement | null>(null);
let previousFocus: HTMLElement | null = null;

function focusables(): HTMLElement[] {
  if (!dialogRef.value) {
    return [];
  }
  return Array.from(
    dialogRef.value.querySelectorAll<HTMLElement>(
      'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
    )
  ).filter((element) => element.offsetParent !== null);
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === "Escape") {
    event.stopPropagation();
    emit("close");
    return;
  }
  if (event.key !== "Tab") {
    return;
  }
  const items = focusables();
  if (items.length === 0) {
    return;
  }
  const first = items[0];
  const last = items[items.length - 1];
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault();
    last.focus();
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault();
    first.focus();
  }
}

watch(
  () => props.open,
  async (open) => {
    if (open) {
      previousFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
      lockBodyScroll();
      await nextTick();
      const items = focusables();
      (items[0] ?? dialogRef.value)?.focus();
    } else {
      unlockBodyScroll();
      previousFocus?.focus();
      previousFocus = null;
    }
  }
);

onBeforeUnmount(() => {
  if (props.open) {
    unlockBodyScroll();
  }
});
</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="modal-layer" @keydown="onKeydown">
      <div class="modal-layer__backdrop" aria-hidden="true" @click="closeOnBackdrop && emit('close')" />
      <div
        ref="dialogRef"
        class="modal"
        :class="`modal--${size}`"
        role="dialog"
        aria-modal="true"
        :aria-labelledby="titleId"
        :aria-describedby="description ? descriptionId : undefined"
        tabindex="-1"
      >
        <header class="modal__header">
          <div>
            <h2 :id="titleId" class="modal__title">{{ title }}</h2>
            <p v-if="description" :id="descriptionId" class="modal__description">{{ description }}</p>
          </div>
          <AppButton variant="ghost" size="sm" icon="x" aria-label="关闭" @click="emit('close')" />
        </header>
        <div class="modal__body"><slot /></div>
        <footer v-if="$slots.footer" class="modal__footer"><slot name="footer" /></footer>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.modal-layer { position: fixed; inset: 0; z-index: var(--z-modal); display: flex; align-items: center; justify-content: center; padding: var(--space-6); }
.modal-layer__backdrop { position: absolute; inset: 0; background: var(--overlay-backdrop-strong); }
.modal {
  position: relative;
  width: 100%;
  max-height: min(86vh, 760px);
  display: flex;
  flex-direction: column;
  background: var(--color-surface);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-lg);
  outline: none;
}
.modal--sm { max-width: 420px; }
.modal--md { max-width: 560px; }
.modal--lg { max-width: 760px; }
.modal__header { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-4); padding: var(--space-5) var(--space-6); border-bottom: var(--border-default); }
.modal__title { font-size: var(--text-lg); }
.modal__description { margin-top: var(--space-1); color: var(--color-text-tertiary); font-size: var(--text-sm); }
.modal__body { padding: var(--space-6); overflow-y: auto; }
.modal__footer { display: flex; align-items: center; justify-content: flex-end; gap: var(--space-3); padding: var(--space-4) var(--space-6); border-top: var(--border-default); background: var(--color-surface-sunken); border-radius: 0 0 var(--radius-lg) var(--radius-lg); }
</style>