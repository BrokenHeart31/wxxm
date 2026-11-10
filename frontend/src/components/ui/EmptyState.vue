<script setup lang="ts">
import AppIcon from "./AppIcon.vue";

withDefaults(
  defineProps<{
    title: string;
    description?: string;
    icon?: string;
    /** 紧凑版：用于表格/列表内部，避免空状态把卡片撑得过高。 */
    compact?: boolean;
  }>(),
  { description: "", icon: "info", compact: false }
);
</script>

<template>
  <div class="empty" :class="{ 'empty--compact': compact }">
    <div class="empty__art" aria-hidden="true">
      <span class="empty__ring empty__ring--outer" />
      <span class="empty__ring empty__ring--inner" />
      <span class="empty__icon"><AppIcon :name="icon" :size="20" /></span>
    </div>
    <h3 class="empty__title">{{ title }}</h3>
    <p v-if="description" class="empty__description">{{ description }}</p>
    <div v-if="$slots.default" class="empty__action"><slot /></div>
  </div>
</template>

<style scoped>
.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  padding: var(--space-10) var(--space-6);
  text-align: center;
}
.empty__art {
  position: relative;
  display: grid;
  place-items: center;
  width: 68px;
  height: 68px;
  margin-bottom: var(--space-3);
}
.empty__ring {
  position: absolute;
  border-radius: 50%;
  border: 1px dashed var(--color-border-strong);
}
.empty__ring--outer { inset: 0; opacity: 0.55; }
.empty__ring--inner { inset: 10px; border-style: solid; border-color: var(--color-border); }
.empty__icon {
  position: relative;
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: var(--color-surface);
  border: var(--border-default);
  box-shadow: var(--shadow-sm);
  color: var(--color-text-tertiary);
}
.empty__title { font-size: var(--text-md); font-weight: var(--weight-semibold); }
.empty__description { max-width: 56ch; color: var(--color-text-tertiary); font-size: var(--text-sm); }
.empty__action { margin-top: var(--space-3); }

.empty--compact { padding: var(--space-7) var(--space-5); gap: 4px; }
.empty--compact .empty__art { width: 46px; height: 46px; margin-bottom: 2px; }
.empty--compact .empty__ring--inner { inset: 7px; }
.empty--compact .empty__icon { width: 26px; height: 26px; }
.empty--compact .empty__title { font-size: var(--text-sm); }
.empty--compact .empty__description { font-size: var(--text-xs); }
.empty--compact .empty__action { margin-top: var(--space-2); }
</style>
