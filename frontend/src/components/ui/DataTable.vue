<script setup lang="ts">
import EmptyState from "./EmptyState.vue";
import ErrorState from "./ErrorState.vue";
import LoadingState from "./LoadingState.vue";

export interface TableColumn {
  key: string;
  label: string;
  align?: "left" | "center" | "right";
  width?: string;
}

withDefaults(
  defineProps<{
    columns: TableColumn[];
    loading?: boolean;
    error?: string | null;
    empty?: boolean;
    emptyTitle?: string;
    emptyDescription?: string;
    caption: string;
    minWidth?: string;
    /** 骨架屏行数：默认 6。**列表页应传当前每页条数**，否则"6 行骨架 → 20 行数据"会把页脚顶走（CLS）。 */
    skeletonRows?: number;
    /** 紧凑模式：详情页内嵌表格，行高更小。 */
    compact?: boolean;
  }>(),
  {
    loading: false,
    error: null,
    empty: false,
    emptyTitle: "暂无数据",
    emptyDescription: "当前筛选条件下没有记录。",
    minWidth: "880px",
    skeletonRows: 6,
    compact: false
  }
);
defineEmits<{ retry: [] }>();
</script>

<template>
  <section class="table-card" :class="{ 'table-card--compact': compact }" aria-live="polite">
    <div v-if="$slots.toolbar" class="table-card__toolbar">
      <slot name="toolbar" />
    </div>

    <LoadingState v-if="loading" variant="table" :rows="skeletonRows" />
    <ErrorState v-else-if="error" :message="error" @retry="$emit('retry')" />
    <EmptyState v-else-if="empty" compact :title="emptyTitle" :description="emptyDescription">
      <slot name="empty-action" />
    </EmptyState>
    <!-- 可聚焦的滚动区域：窄屏下表格会横向溢出，键盘用户需要能直接滚动它（WCAG 2.1.1） -->
    <div v-else class="table-scroll" role="region" aria-label="数据表格（可横向滚动）" tabindex="0">
      <table :style="{ minWidth }">
        <caption class="visually-hidden">{{ caption }}</caption>
        <thead>
          <tr>
            <th
              v-for="column in columns"
              :key="column.key"
              scope="col"
              :style="{ width: column.width, textAlign: column.align ?? 'left' }"
            >
              {{ column.label }}
            </th>
          </tr>
        </thead>
        <tbody>
          <slot />
        </tbody>
      </table>
    </div>

    <div v-if="$slots.footer" class="table-card__footer">
      <slot name="footer" />
    </div>
  </section>
</template>

<style scoped>
.table-card {
  position: relative;
  background: var(--color-surface);
  border: var(--border-default);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xs);
  overflow: hidden;
}
.table-card__toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4) var(--space-5);
  border-bottom: var(--border-default);
  background: var(--color-surface-inset);
  flex-wrap: wrap;
}
.table-card__footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4) var(--space-5);
  border-top: var(--border-default);
  background: var(--color-surface-inset);
  flex-wrap: wrap;
}
.table-scroll { overflow-x: auto; }
.table-scroll:focus-visible { outline: 2px solid var(--color-primary); outline-offset: -2px; }
table { width: 100%; }

thead th {
  position: sticky;
  top: 0;
  z-index: var(--z-sticky);
  padding: 10px var(--space-5);
  background: var(--color-surface-sunken);
  border-bottom: 1px solid var(--color-border);
  color: var(--color-text-tertiary);
  font-size: 11px;
  font-weight: var(--weight-semibold);
  letter-spacing: 0.055em;
  text-transform: uppercase;
  white-space: nowrap;
}
tbody :deep(tr) {
  border-bottom: 1px solid var(--color-border-subtle);
  transition: background-color var(--duration-fast) var(--ease-standard);
}
tbody :deep(tr:last-child) { border-bottom: none; }
tbody :deep(tr:hover) { background: var(--color-surface-sunken); }
tbody :deep(td) {
  height: var(--table-row-height);
  padding: 10px var(--space-5);
  font-size: var(--text-sm);
  color: var(--color-text-secondary);
  vertical-align: middle;
}
tbody :deep(th) {
  height: var(--table-row-height);
  padding: 10px var(--space-5);
  font-size: var(--text-sm);
  font-weight: var(--weight-medium);
  color: var(--color-text);
  text-align: left;
  vertical-align: middle;
}
/* 行首的主标识（单号/名称）需要比其余列更“实”，否则整张表没有焦点 */
tbody :deep(td:first-child),
tbody :deep(th:first-child) { color: var(--color-text); }

.table-card--compact tbody :deep(td),
.table-card--compact tbody :deep(th) { height: 44px; padding: 8px var(--space-4); font-size: var(--text-xs); }
.table-card--compact thead th { padding: 8px var(--space-4); }

@media (max-width: 720px) {
  .table-card__toolbar, .table-card__footer { padding: var(--space-3) var(--space-4); }
  tbody :deep(td), tbody :deep(th) { padding: 10px var(--space-4); }
}
</style>
