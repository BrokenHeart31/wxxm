<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { DEVICE_RESOURCES } from "@/device-graph/catalog";
import type { DeviceComponent, DeviceGraphMatch, Hotspot } from "@/device-graph/types";

/**
 * 设备结构图（`P6` / 6.3）。
 *
 * <p>实现要点（每条都对应任务书的硬要求）：
 * <ol>
 *   <li><b>缩放不错位</b>：底图用 `<image>` 画在 `<svg viewBox>` 里，热点是同一坐标系里的
 *       `<polygon>`；缩放通过 `<g transform>` 完成，两者一起变换。**没有**用 CSS 绝对定位
 *       把圆点叠在 `<img>` 上（那种做法一改尺寸就漂）。</li>
 *   <li><b>多选</b>：点击切换单个部件；选择集由父组件持有（`v-model:selected`），
 *       切换视图不会丢已选部件。</li>
 *   <li><b>键盘</b>：每个部件的第一个热点是 `role=button` + `tabindex=0`，回车/空格切换；
 *       下方另有一排部件按钮，读屏用户可以不依赖图形坐标。</li>
 *   <li><b>悬停提示</b>：用 SVG 内 `<g>` 画，随缩放一起走，不会出现"提示框留在原地"。</li>
 * </ol>
 */
const props = defineProps<{
  match: DeviceGraphMatch;
  viewId: string;
  selected: string[];
}>();

const emit = defineEmits<{
  "update:viewId": [value: string];
  "update:selected": [value: string[]];
  "focus-component": [value: DeviceComponent];
}>();

const hover = ref<{ component: DeviceComponent; hotspot: Hotspot } | null>(null);
const zoom = ref(1);

const view = computed(
  () => props.match.family.views.find((item) => item.viewId === props.viewId) ?? props.match.family.views[0]
);
const components = computed(() => view.value.components);
const resourceUrl = computed(() => DEVICE_RESOURCES[view.value.resourceId] ?? "");
const selectedSet = computed(() => new Set(props.selected));

const zoomTransform = computed(() => {
  const factor = zoom.value;
  if (factor === 1) {
    return undefined;
  }
  return `translate(320 240) scale(${factor}) translate(-320 -240)`;
});

const tooltip = computed(() => {
  if (!hover.value) {
    return null;
  }
  const { component, hotspot } = hover.value;
  const width = Math.min(300, 22 + component.name.length * 14);
  const x = Math.min(Math.max(hotspot.labelAt.x - width / 2, 8), 632 - width);
  const y = Math.min(Math.max(hotspot.labelAt.y - 34, 8), 440);
  return { x, y, width, name: component.name, hint: "点击切换选择" };
});

function isSelected(id: string): boolean {
  return selectedSet.value.has(id);
}

function toggle(component: DeviceComponent): void {
  const next = new Set(props.selected);
  if (next.has(component.id)) {
    next.delete(component.id);
  } else {
    next.add(component.id);
  }
  emit("update:selected", Array.from(next));
  emit("focus-component", component);
}

function clearSelection(): void {
  emit("update:selected", []);
}

function zoomIn(): void {
  zoom.value = Math.min(2.4, Number((zoom.value + 0.2).toFixed(1)));
}

function zoomOut(): void {
  zoom.value = Math.max(1, Number((zoom.value - 0.2).toFixed(1)));
}

function resetZoom(): void {
  zoom.value = 1;
}

function setHover(component: DeviceComponent, hotspot: Hotspot): void {
  hover.value = { component, hotspot };
}

function clearHover(): void {
  hover.value = null;
}

// 换视图/换设备时清掉悬停与缩放，避免把上一张图的状态带过去。
watch(
  () => [props.viewId, props.match.family.modelFamily],
  () => {
    hover.value = null;
    zoom.value = 1;
  }
);
</script>

<template>
  <section class="diagram" aria-label="设备结构图">
    <header class="diagram__head">
      <div class="diagram__views" role="tablist" aria-label="设备视图">
        <button
          v-for="item in match.family.views"
          :key="item.viewId"
          type="button"
          role="tab"
          class="diagram__tab"
          :class="{ 'is-active': item.viewId === view.viewId }"
          :aria-selected="item.viewId === view.viewId"
          @click="emit('update:viewId', item.viewId)"
        >
          {{ item.label }}
        </button>
      </div>
      <div class="diagram__tools">
        <span class="diagram__zoom" aria-live="polite">{{ Math.round(zoom * 100) }}%</span>
        <button type="button" class="diagram__tool" aria-label="缩小" :disabled="zoom <= 1" @click="zoomOut">−</button>
        <button type="button" class="diagram__tool" aria-label="放大" :disabled="zoom >= 2.4" @click="zoomIn">+</button>
        <button type="button" class="diagram__tool diagram__tool--text" :disabled="zoom === 1" @click="resetZoom">复位</button>
      </div>
    </header>

    <div class="diagram__canvas">
      <svg
        class="diagram__svg"
        :viewBox="view.viewBox"
        preserveAspectRatio="xMidYMid meet"
        role="group"
        :aria-label="`${match.family.label} · ${view.label}`"
      >
        <g :transform="zoomTransform">
          <image :href="resourceUrl" x="0" y="0" width="640" height="480" preserveAspectRatio="none" />

          <g
            v-for="component in components"
            :key="component.id"
            class="hotspot-group"
            :class="{ 'is-selected': isSelected(component.id), 'is-hover': hover?.component.id === component.id }"
          >
            <polygon
              v-for="(hotspot, index) in component.hotspots"
              :key="hotspot.id"
              :points="hotspot.points"
              class="hotspot"
              :class="{ 'is-selected': isSelected(component.id), 'is-hover': hover?.component.id === component.id }"
              :tabindex="index === 0 ? 0 : -1"
              role="button"
              :aria-pressed="isSelected(component.id)"
              :aria-label="`${component.name}${isSelected(component.id) ? '（已选择）' : ''}；回车切换选择`"
              vector-effect="non-scaling-stroke"
              @click.stop="toggle(component)"
              @keydown.enter.prevent="toggle(component)"
              @keydown.space.prevent="toggle(component)"
              @mouseenter="setHover(component, hotspot)"
              @mouseleave="clearHover"
              @focus="setHover(component, hotspot)"
              @blur="clearHover"
            />
          </g>

          <g v-if="tooltip" class="tooltip" pointer-events="none" aria-hidden="true">
            <rect :x="tooltip.x" :y="tooltip.y" :width="tooltip.width" height="30" rx="6" />
            <text :x="tooltip.x + 10" :y="tooltip.y + 19">{{ tooltip.name }} · {{ tooltip.hint }}</text>
          </g>
        </g>
      </svg>
    </div>

    <p class="diagram__caption">
      {{ view.caption }}
      <span class="diagram__badge">通用结构图 · {{ view.resourceId }}@{{ view.resourceVersion }}</span>
    </p>

    <div class="diagram__legend">
      <div class="diagram__chips" role="group" aria-label="可选择部件">
        <button
          v-for="component in components"
          :key="component.id"
          type="button"
          class="chip"
          :class="{ 'is-selected': isSelected(component.id) }"
          :aria-pressed="isSelected(component.id)"
          @click="toggle(component)"
          @mouseenter="setHover(component, component.hotspots[0])"
          @mouseleave="clearHover"
        >
          {{ component.name }}
        </button>
      </div>
      <button v-if="selected.length" type="button" class="diagram__clear" @click="clearSelection">
        清空选择（{{ selected.length }}）
      </button>
    </div>
  </section>
</template>

<style scoped>
.diagram {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}
.diagram__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  flex-wrap: wrap;
}
.diagram__views {
  display: inline-flex;
  padding: 3px;
  border: var(--border-default);
  border-radius: var(--radius-md);
  background: var(--color-surface-muted, #f3f4f6);
}
.diagram__tab {
  border: 0;
  background: transparent;
  padding: var(--space-1) var(--space-3);
  border-radius: var(--radius-sm);
  font-size: var(--text-xs);
  color: var(--color-text-secondary);
  cursor: pointer;
}
.diagram__tab.is-active {
  background: var(--color-surface);
  color: var(--color-text-primary);
  box-shadow: var(--shadow-xs);
  font-weight: var(--weight-semibold);
}
.diagram__tab:focus-visible {
  outline: 2px solid var(--color-focus, #2563eb);
  outline-offset: 1px;
}
.diagram__tools {
  display: inline-flex;
  align-items: center;
  gap: var(--space-1);
}
.diagram__zoom {
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: var(--text-xs);
  color: var(--color-text-tertiary);
  min-width: 40px;
  text-align: right;
}
.diagram__tool {
  min-width: 28px;
  height: 28px;
  border: var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  color: var(--color-text-primary);
  cursor: pointer;
  font-size: var(--text-sm);
}
.diagram__tool:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
.diagram__tool--text {
  padding: 0 var(--space-2);
  font-size: var(--text-xs);
}
.diagram__canvas {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: #eef0f3;
  overflow: hidden;
}
.diagram__svg {
  display: block;
  width: 100%;
  height: auto;
  max-height: 520px;
}
.hotspot {
  fill: rgba(37, 99, 235, 0.05);
  stroke: rgba(37, 99, 235, 0.28);
  stroke-width: 1;
  cursor: pointer;
  transition: fill 120ms ease, stroke 120ms ease;
}
.hotspot.is-hover {
  fill: rgba(37, 99, 235, 0.14);
  stroke: rgba(37, 99, 235, 0.7);
}
.hotspot.is-selected {
  fill: rgba(37, 99, 235, 0.22);
  stroke: #2563eb;
  stroke-width: 2;
}
.hotspot:focus-visible {
  outline: none;
  fill: rgba(37, 99, 235, 0.2);
  stroke: #1d4ed8;
  stroke-width: 2.5;
}
.tooltip rect {
  fill: rgba(17, 24, 39, 0.92);
}
.tooltip text {
  fill: #f9fafb;
  font-size: 11px;
  font-family: var(--font-sans, system-ui, sans-serif);
}
.diagram__caption {
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  line-height: 1.6;
}
.diagram__badge {
  margin-left: var(--space-2);
  padding: 1px var(--space-2);
  border-radius: var(--radius-sm);
  background: var(--color-surface-muted, #f3f4f6);
  color: var(--color-text-tertiary);
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: 10px;
  white-space: nowrap;
}
.diagram__legend {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
  flex-wrap: wrap;
}
.diagram__chips {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-1);
}
.chip {
  padding: 3px var(--space-2);
  border: var(--border-default);
  border-radius: 999px;
  background: var(--color-surface);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  cursor: pointer;
}
.chip.is-selected {
  border-color: #2563eb;
  background: rgba(37, 99, 235, 0.1);
  color: #1d4ed8;
  font-weight: var(--weight-semibold);
}
.chip:focus-visible {
  outline: 2px solid var(--color-focus, #2563eb);
  outline-offset: 1px;
}
.diagram__clear {
  border: 0;
  background: transparent;
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
  cursor: pointer;
  text-decoration: underline;
}
</style>
