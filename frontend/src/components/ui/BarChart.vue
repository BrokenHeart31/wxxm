<script setup lang="ts">
import { computed } from "vue";

export interface BarDatum {
  label: string;
  value: number;
  tone?: string;
}

const props = withDefaults(
  defineProps<{
    data: BarDatum[];
    title: string;
    description?: string;
    unit?: string;
    max?: number;
  }>(),
  { description: "", unit: "单", max: 0 }
);

const peak = computed(() => {
  const values = props.data.map((item) => item.value);
  const highest = Math.max(0, ...values);
  return props.max > 0 ? Math.max(props.max, highest) : Math.max(highest, 1);
});

function width(value: number): string {
  return `${Math.round((value / peak.value) * 100)}%`;
}
</script>

<template>
  <figure class="chart">
    <figcaption class="chart__caption">
      <span class="chart__title">{{ title }}</span>
      <span v-if="description" class="chart__desc">{{ description }}</span>
    </figcaption>
    <div class="chart__rows" role="img" :aria-label="`${title}：${data.map((d) => `${d.label} ${d.value}${unit}`).join('，')}`">
      <div v-for="item in data" :key="item.label" class="chart__row">
        <span class="chart__label">{{ item.label }}</span>
        <span class="chart__track">
          <span class="chart__bar" :class="`chart__bar--${item.tone ?? 'primary'}`" :style="{ width: width(item.value) }" />
        </span>
        <span class="chart__value mono">{{ item.value }}<span class="chart__unit">{{ unit }}</span></span>
      </div>
    </div>
    <p class="chart__axis">横轴：数量（{{ unit }}）；纵轴：工单状态。数据为当前实时查询结果。</p>
  </figure>
</template>

<style scoped>
.chart { margin: 0; display: flex; flex-direction: column; gap: var(--space-4); }
.chart__caption { display: flex; flex-direction: column; gap: var(--space-1); }
.chart__title { font-size: var(--text-sm); font-weight: var(--weight-semibold); }
.chart__desc { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.chart__rows { display: flex; flex-direction: column; gap: var(--space-3); }
.chart__row { display: grid; grid-template-columns: 72px 1fr 64px; align-items: center; gap: var(--space-3); }
.chart__label { color: var(--color-text-secondary); font-size: var(--text-xs); white-space: nowrap; }
.chart__track { height: 10px; background: var(--color-surface-sunken); border-radius: var(--radius-pill); overflow: hidden; }
.chart__bar { display: block; height: 100%; min-width: 2px; border-radius: var(--radius-pill); background: var(--color-primary); transition: width var(--duration-slow) var(--ease-standard); }
.chart__bar--info { background: var(--chart-2); }
.chart__bar--warning { background: var(--chart-3); }
.chart__bar--success { background: var(--chart-5); }
.chart__bar--neutral { background: var(--chart-6); }
.chart__bar--danger { background: var(--color-danger); }
.chart__value { text-align: right; font-size: var(--text-xs); color: var(--color-text); font-variant-numeric: tabular-nums; }
.chart__unit { color: var(--color-text-tertiary); margin-left: 2px; }
.chart__axis { color: var(--color-text-tertiary); font-size: 10px; }
@media (prefers-reduced-motion: reduce) { .chart__bar { transition: none; } }
</style>
