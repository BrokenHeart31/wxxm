<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, useId, watch } from "vue";
import AppButton from "./AppButton.vue";
import { lockBodyScroll, unlockBodyScroll } from "@/utils/scrollLock";

const props = withDefaults(
  defineProps<{
    open: boolean;
    title: string;
    description?: string;
  }>(),
  { description: "" }
);
const emit = defineEmits<{ close: [] }>();
const titleId = useId();
const panelRef = ref<HTMLElement | null>(null);
let previousFocus: HTMLElement | null = null;

function focusables(): HTMLElement[] {
  if (!panelRef.value) return [];
  return Array.from(
    panelRef.value.querySelectorAll<HTMLElement>(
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
  if (event.key !== "Tab") return;
  const items = focusables();
  if (items.length === 0) return;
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
      panelRef.value?.focus();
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
    <div v-if="open" class="drawer-layer" @keydown="onKeydown">
      <div class="drawer-layer__backdrop" aria-hidden="true" @click="emit('close')" />
      <aside
        ref="panelRef"
        class="drawer"
        role="dialog"
        aria-modal="true"
        :aria-labelledby="titleId"
        tabindex="-1"
      >
        <header class="drawer__header">
          <div>
            <h2 :id="titleId" class="drawer__title">{{ title }}</h2>
            <p v-if="description" class="drawer__description">{{ description }}</p>
          </div>
          <AppButton variant="ghost" size="sm" icon="x" aria-label="关闭" @click="emit('close')" />
        </header>
        <div class="drawer__body"><slot /></div>
        <footer v-if="$slots.footer" class="drawer__footer"><slot name="footer" /></footer>
      </aside>
    </div>
  </Teleport>
</template>

<style scoped>
.drawer-layer { position: fixed; inset: 0; z-index: var(--z-drawer); display: flex; justify-content: flex-end; }
.drawer-layer__backdrop { position: absolute; inset: 0; background: var(--overlay-backdrop); }
.drawer {
  position: relative;
  width: min(560px, 100%);
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--color-surface);
  box-shadow: var(--shadow-lg);
  outline: none;
  animation: slide-in var(--duration-base) var(--ease-standard);
}
.drawer__header { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-4); padding: var(--space-5) var(--space-6); border-bottom: var(--border-default); }
.drawer__title { font-size: var(--text-lg); }
.drawer__description { margin-top: var(--space-1); color: var(--color-text-tertiary); font-size: var(--text-sm); }
.drawer__body { flex: 1; overflow-y: auto; padding: var(--space-6); }
.drawer__footer { display: flex; justify-content: flex-end; gap: var(--space-3); padding: var(--space-4) var(--space-6); border-top: var(--border-default); }
@keyframes slide-in { from { transform: translateX(24px); opacity: 0.6; } to { transform: translateX(0); opacity: 1; } }
@media (prefers-reduced-motion: reduce) { .drawer { animation: none; } }
</style>