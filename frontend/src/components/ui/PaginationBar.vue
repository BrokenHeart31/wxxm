<script setup lang="ts">
import { computed } from "vue";
import AppButton from "./AppButton.vue";

const props = withDefaults(
  defineProps<{
    current: number;
    size: number;
    total: number;
    pages: number;
    sizes?: number[];
  }>(),
  { sizes: () => [10, 20, 50] }
);

const emit = defineEmits<{ "update:page": [page: number]; "update:size": [size: number] }>();

const from = computed(() => (props.total === 0 ? 0 : (props.current - 1) * props.size + 1));
const to = computed(() => Math.min(props.current * props.size, props.total));
const canPrev = computed(() => props.current > 1);
const canNext = computed(() => props.current < Math.max(props.pages, 1));

function go(page: number): void {
  if (page >= 1 && page <= Math.max(props.pages, 1) && page !== props.current) {
    emit("update:page", page);
  }
}
</script>

<template>
  <nav class="pagination" aria-label="分页">
    <p class="pagination__summary">
      第 {{ from }}–{{ to }} 条 / 共 {{ total }} 条
    </p>
    <div class="pagination__controls">
      <label class="pagination__size">
        <span>每页</span>
        <select :value="size" @change="emit('update:size', Number(($event.target as HTMLSelectElement).value))">
          <option v-for="option in sizes" :key="option" :value="option">{{ option }}</option>
        </select>
      </label>
      <AppButton variant="ghost" size="sm" icon="chevronLeft" :disabled="!canPrev" @click="go(current - 1)">
        上一页
      </AppButton>
      <span class="pagination__page mono" aria-current="page">{{ current }} / {{ Math.max(pages, 1) }}</span>
      <AppButton variant="ghost" size="sm" :disabled="!canNext" @click="go(current + 1)">
        下一页
      </AppButton>
    </div>
  </nav>
</template>

<style scoped>
.pagination { display: flex; align-items: center; justify-content: space-between; gap: var(--space-4); width: 100%; flex-wrap: wrap; }
.pagination__summary { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.pagination__controls { display: flex; align-items: center; gap: var(--space-3); }
.pagination__size { display: inline-flex; align-items: center; gap: var(--space-2); color: var(--color-text-tertiary); font-size: var(--text-xs); }
.pagination__size select {
  height: 28px;
  padding: 0 var(--space-2);
  border: var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--color-surface);
}
.pagination__page { color: var(--color-text-secondary); font-size: var(--text-xs); }
</style>
