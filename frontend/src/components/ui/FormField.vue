<script setup lang="ts">
withDefaults(
  defineProps<{
    label: string;
    forId?: string;
    required?: boolean;
    hint?: string;
    error?: string | null;
  }>(),
  { forId: "", required: false, hint: "", error: null }
);
</script>

<template>
  <div class="field" :class="{ 'field--error': !!error }">
    <label class="field__label" :for="forId || undefined">
      {{ label }}
      <span v-if="required" class="field__required" aria-hidden="true">*</span>
      <span v-if="required" class="visually-hidden">必填</span>
    </label>
    <slot />
    <p v-if="error" class="field__error" role="alert">{{ error }}</p>
    <p v-else-if="hint" class="field__hint">{{ hint }}</p>
  </div>
</template>

<style scoped>
.field { display: flex; flex-direction: column; gap: var(--space-2); min-width: 0; }
.field__label {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  font-weight: var(--weight-medium);
}
.field__required { color: var(--color-danger); margin-left: 2px; }
.field__hint { color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.45; }
.field__error { color: var(--color-danger); font-size: var(--text-xs); }
.field--error :deep(.input),
.field--error :deep(.select),
.field--error :deep(.textarea) {
  border-color: var(--color-danger);
  box-shadow: var(--shadow-focus-danger);
}
</style>
