<script setup lang="ts">
import { computed } from "vue";
import { ORDER_STATUS_LIST } from "@/utils/orderStatus";

const props = defineProps<{ current: number }>();

/** 正常主链（10~70）；80 是异常终态，单独呈现，不参与"进度"。 */
const steps = computed(() => ORDER_STATUS_LIST.filter((status) => status.code !== 80));
const cancelled = computed(() => props.current === 80);

const stateOf = (code: number): "done" | "current" | "upcoming" => {
  if (cancelled.value) return "upcoming";
  if (code < props.current) return "done";
  if (code === props.current) return "current";
  return "upcoming";
};
</script>

<template>
  <ol class="stepper" :class="{ 'stepper--cancelled': cancelled }" aria-label="工单进度">
    <li v-for="step in steps" :key="step.code" class="step" :class="`step--${stateOf(step.code)}`">
      <span class="step__marker" aria-hidden="true">
        <template v-if="stateOf(step.code) === 'done'">✓</template>
        <template v-else>{{ step.code / 10 }}</template>
      </span>
      <span class="step__label">{{ step.label }}</span>
      <span v-if="stateOf(step.code) === 'current'" class="visually-hidden">当前阶段</span>
    </li>
    <li v-if="cancelled" class="step step--cancelled">
      <span class="step__marker" aria-hidden="true">×</span>
      <span class="step__label">已取消</span>
      <span class="visually-hidden">当前阶段</span>
    </li>
  </ol>
</template>

<style scoped>
.stepper { display: flex; align-items: flex-start; gap: 0; overflow-x: auto; padding: var(--space-2) 0; }
.step { position: relative; display: flex; flex-direction: column; align-items: center; gap: var(--space-2); min-width: 84px; flex: 1 0 auto; text-align: center; }
.step::before { content: ""; position: absolute; top: 13px; left: -50%; width: 100%; height: 1px; background: var(--color-border); }
.step:first-child::before { display: none; }
.step--done::before, .step--current::before { background: var(--color-primary-soft-border); }
.step__marker {
  position: relative; z-index: 1;
  display: inline-flex; align-items: center; justify-content: center;
  width: 26px; height: 26px;
  border: 1px solid var(--color-border-strong);
  border-radius: 50%;
  background: var(--color-surface);
  color: var(--color-text-tertiary);
  font-size: 10px;
}
.step--done .step__marker { border-color: var(--color-primary); background: var(--color-primary); color: var(--color-white); }
.step--current .step__marker { border-color: var(--color-primary); background: var(--color-primary-soft); color: var(--color-primary); box-shadow: 0 0 0 3px var(--color-primary-soft); }
.step__label { font-size: 10px; color: var(--color-text-tertiary); white-space: nowrap; }
.step--done .step__label, .step--current .step__label { color: var(--color-text); }
.step--current .step__label { font-weight: var(--weight-semibold); }
.step--cancelled .step__marker { border-color: var(--color-danger); background: var(--color-danger); color: var(--color-white); }
.step--cancelled .step__label { color: var(--color-danger); font-weight: var(--weight-semibold); }
.stepper--cancelled .step:not(.step--cancelled) { opacity: 0.45; }
</style>
