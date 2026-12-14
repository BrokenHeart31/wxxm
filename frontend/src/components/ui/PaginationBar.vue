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
  <nav v-if="total > 0 || canPrev" class="pagination" aria-label="分页">
    <p class="pagination__summary">
      第 <strong>{{ from }}–{{ to }}</strong> 条 / 共 {{ total }} 条
    </p>
    <div class="pagination__controls">
      <label class="pagination__size">
        <span>每页</span>
        <select class="select select--sm" :value="size" @change="emit('update:size', Number(($event.target as HTMLSelectElement).value))">
          <option v-for="option in sizes" :key="option" :value="option">{{ option }}</option>
        </select>
      </label>
      <div class="pagination__pager">
        <AppButton variant="ghost" size="sm" icon="chevronLeft" :disabled="!canPrev" @click="go(current - 1)">
          上一页
        </AppButton>
        <span class="pagination__page mono" aria-current="page">{{ current }} / {{ Math.max(pages, 1) }}</span>
        <AppButton variant="ghost" size="sm" icon="chevronRight" icon-right :disabled="!canNext" @click="go(current + 1)">
          下一页
        </AppButton>
      </div>
    </div>
  </nav>
</template>

<style scoped>
.pagination { display: flex; align-items: center; justify-content: space-between; gap: var(--space-4); width: 100%; flex-wrap: wrap; }
.pagination__summary { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.pagination__summary strong { color: var(--color-text-secondary); font-weight: var(--weight-medium); font-variant-numeric: tabular-nums; }
.pagination__controls { display: flex; align-items: center; gap: var(--space-4); flex-wrap: wrap; }
.pagination__size { display: inline-flex; align-items: center; gap: var(--space-2); color: var(--color-text-tertiary); font-size: var(--text-xs); }
.pagination__size .select { width: 68px; height: 28px; padding: 0 var(--space-6) 0 var(--space-3); font-size: var(--text-xs); }
.pagination__pager { display: inline-flex; align-items: center; gap: var(--space-2); }
.pagination__page {
  min-width: 54px;
  text-align: center;
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  padding: 4px 8px;
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
}
</style>
