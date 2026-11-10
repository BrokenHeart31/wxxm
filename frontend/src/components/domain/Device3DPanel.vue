<script setup lang="ts">
/**
 * 设备 3D 结构面板（笔记本 / 平板 / 手机共用）。
 *
 * <p>**能做什么**：旋转缩放、爆炸拆解（可拖进度）、点选部件、聚焦、隔离、显隐、
 * 正交切换、自动旋转、部件业务说明与知识库检索入口。
 *
 * <p>**不做什么**：不判定故障、不生成报价、不扣库存。部件说明是维修常识，
 * 最终结论仍在诊断/质检流程里由人提交。
 *
 * <p>**降级**：WebGL 不可用或上下文丢失时，显示可读的部件清单与提示，不留下空白画布。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { RouterLink } from "vue-router";
import { PART_INDEX, partInfo, resolveDeviceKind } from "@/three/catalog3d";
import type { DeviceKind } from "@/three/types";
import type { DeviceScene, ScreenPoint } from "@/three/DeviceScene";
import { isLowPowerDevice } from "@/motion/gsap";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";

const props = withDefaults(
  defineProps<{
    brand?: string;
    model?: string;
    deviceType?: string | null;
    orderId?: number | null;
    /** 紧凑模式：用于列表页弹窗，降低视口高度。 */
    compact?: boolean;
  }>(),
  { brand: "", model: "", deviceType: null, orderId: null, compact: false }
);

const ui = useUiStore();
const auth = useAuthStore();
const host = ref<HTMLElement | null>(null);
const scene = ref<DeviceScene | null>(null);
const kind = ref<DeviceKind>(resolveDeviceKind(props.deviceType, `${props.brand} ${props.model}`));
const selectedId = ref<string | null>(null);
const hoverId = ref<string | null>(null);
const explode = ref(0);
const loading = ref(true);
const failed = ref<string | null>(null);
const isolated = ref(false);
const autoRotate = ref(false);
const ortho = ref(false);
const projection = ref<Record<string, ScreenPoint>>({});
const hidden = ref<Set<string>>(new Set());

const KINDS: { value: DeviceKind; label: string }[] = [
  { value: "LAPTOP", label: "笔记本" },
  { value: "TABLET", label: "平板" },
  { value: "PHONE", label: "手机" }
];

const parts = computed(() => PART_INDEX[kind.value]);
const selected = computed(() => (selectedId.value ? partInfo(selectedId.value) : null));
const selectedEntry = computed(() => parts.value.find((part) => part.id === selectedId.value) ?? null);
const stages = computed(() => {
  const groups: Record<number, typeof parts.value> = { 1: [], 2: [], 3: [], 4: [] };
  for (const part of parts.value) {
    (groups[part.stage] ?? groups[4]).push(part);
  }
  return groups;
});
const stageLabels: Record<number, string> = {
  1: "外壳与总成",
  2: "输入与模组",
  3: "板级与能源",
  4: "细节与接口"
};

/** 视口内只保留 3 个关键热点，避免"贴满标签"挡住模型。 */
const hotspotIds = computed(() => parts.value.slice(0, 3).map((part) => part.id));

const deviceLabel = computed(() => `${props.brand} ${props.model}`.trim() || "未登记设备");
const isDemo = computed(() => true);

function hasWebGL(): boolean {
  try {
    const canvas = document.createElement("canvas");
    return !!(canvas.getContext("webgl2") ?? canvas.getContext("webgl"));
  } catch {
    return false;
  }
}

async function boot(): Promise<void> {
  if (!host.value) {
    return;
  }
  if (!hasWebGL()) {
    loading.value = false;
    failed.value = "当前浏览器或显卡不支持 WebGL，已切换为部件清单模式（功能不受影响）。";
    return;
  }
  try {
    // three 只在真正进入设备分区时下载，列表页不承担 3D 开销
    const { DeviceScene: Scene } = await import("@/three/DeviceScene");
    if (!host.value) {
      return;
    }
    scene.value = new Scene(host.value, kind.value, isLowPowerDevice(), {
      onReady: () => {
        loading.value = false;
      },
      onError: (message) => {
        if (message) {
          failed.value = message;
          loading.value = false;
        } else {
          failed.value = null;
        }
      },
      onSelect: (partId) => {
        selectedId.value = partId;
        if (partId) {
          isolated.value = false;
          scene.value?.isolate(null);
        }
      },
      onFrame: (points) => {
        projection.value = points;
      }
    });
  } catch (error) {
    loading.value = false;
    failed.value = `3D 初始化失败：${error instanceof Error ? error.message : "未知原因"}`;
  }
}

onMounted(() => {
  // 让首屏布局先稳定，再创建 WebGL 上下文（避免拿到 0 宽高）
  requestAnimationFrame(() => boot());
});

onBeforeUnmount(() => {
  scene.value?.dispose();
  scene.value = null;
});

watch(
  () => [props.deviceType, props.brand, props.model] as const,
  () => {
    // 设备档案数据异步到达 / 筛选变化时，3D 形态必须跟随标题，而不是停在旧机型。
    const resolved = resolveDeviceKind(props.deviceType, `${props.brand} ${props.model}`);
    if (resolved !== kind.value) {
      kind.value = resolved;
    }
  }
);

watch(kind, (value) => {
  selectedId.value = null;
  explode.value = 0;
  isolated.value = false;
  hidden.value = new Set();
  scene.value?.setKind(value);
});

function choose(partId: string): void {
  if (selectedId.value === partId) {
    selectedId.value = null;
    scene.value?.select(null, false);
    return;
  }
  selectedId.value = partId;
  scene.value?.select(partId, false);
  scene.value?.focus(partId);
}

function setExplode(value: number): void {
  explode.value = value;
  scene.value?.setExplode(value, true);
}

function toggleExplode(): void {
  setExplode(explode.value > 0.5 ? 0 : 1);
}

function resetView(): void {
  scene.value?.resetView("iso");
  scene.value?.setExplode(0, true);
  explode.value = 0;
}

function toggleIsolate(): void {
  if (!selectedId.value) {
    ui.pushToast("info", "先选择一个部件", "在模型上点击，或从左侧部件清单选择。");
    return;
  }
  isolated.value = !isolated.value;
  scene.value?.isolate(isolated.value ? selectedId.value : null);
}

function toggleRotate(): void {
  autoRotate.value = !autoRotate.value;
  scene.value?.setAutoRotate(autoRotate.value);
}

function toggleProjection(): void {
  ortho.value = scene.value?.toggleProjection() ?? false;
}

function toggleVisibility(partId: string): void {
  const next = new Set(hidden.value);
  if (next.has(partId)) {
    next.delete(partId);
  } else {
    next.add(partId);
  }
  hidden.value = next;
  scene.value?.setPartVisible(partId, !next.has(partId));
}

const explodeLabel = computed(() => `${Math.round(explode.value * 100)}%`);
</script>

<template>
  <section class="viewer" :class="{ 'viewer--compact': compact }" aria-label="设备三维结构">
    <header class="viewer__head">
      <div class="viewer__title">
        <p class="eyebrow"><span class="viewer__tick" aria-hidden="true" />DEVICE STRUCTURE · 3D</p>
        <h2>设备结构拆解</h2>
        <p class="viewer__sub">
          {{ deviceLabel }} · 拖拽旋转、滚轮缩放，点击部件查看维修要点。
          <span v-if="orderId" class="viewer__order">关联工单 #{{ orderId }}</span>
        </p>
      </div>
      <div class="viewer__switches">
        <div class="segmented" role="group" aria-label="设备类型">
          <button
            v-for="item in KINDS"
            :key="item.value"
            type="button"
            class="segmented__item"
            :aria-pressed="kind === item.value"
            :class="{ 'is-active': kind === item.value }"
            @click="kind = item.value"
          >
            {{ item.label }}
          </button>
        </div>
        <span class="viewer__badge" :title="isDemo ? '通用结构示意模型，不代表厂商拆机数据' : ''">
          示意模型
        </span>
      </div>
    </header>

    <div class="viewer__grid">
      <!-- 部件清单 -->
      <aside class="parts" aria-label="部件清单">
        <p class="parts__hint">按拆解阶段分组</p>
        <div v-for="stage in [1, 2, 3, 4]" :key="stage" class="parts__group">
          <p class="parts__stage"><span>{{ stage }}</span>{{ stageLabels[stage] }}</p>
          <div class="parts__list">
            <div
              v-for="part in stages[stage]"
              :key="part.id"
              class="parts__row"
              :class="{ 'is-active': selectedId === part.id, 'is-hidden': hidden.has(part.id) }"
            >
              <button type="button" class="parts__pick" @click="choose(part.id)">
                <span class="parts__dot" aria-hidden="true" />
                <span class="parts__name">{{ part.name }}</span>
              </button>
              <button
                type="button"
                class="parts__eye"
                :aria-label="hidden.has(part.id) ? `显示${part.name}` : `隐藏${part.name}`"
                :title="hidden.has(part.id) ? '显示' : '隐藏'"
                @click="toggleVisibility(part.id)"
              >
                <AppIcon :name="hidden.has(part.id) ? 'minus' : 'eye'" :size="13" />
              </button>
            </div>
          </div>
        </div>
      </aside>

      <!-- 3D 视口 -->
      <div class="stage">
        <div ref="host" class="stage__canvas" :class="{ 'is-loading': loading }" />

        <div v-if="loading" class="stage__loading" role="status">
          <span class="stage__spinner" aria-hidden="true" />
          <p>正在构建结构模型…</p>
          <span class="model-progress" aria-hidden="true">
            <span class="model-progress__bar model-progress__bar--indeterminate" />
          </span>
          <p class="stage__loading-note">不显示虚构百分比；模型就绪即进入交互。</p>
        </div>

        <div v-if="failed" class="stage__fallback" role="alert">
          <AppIcon name="info" :size="18" />
          <p>{{ failed }}</p>
        </div>

        <!-- 热点：由 3D 投影驱动，随相机变化 -->
        <template v-if="!loading && !failed">
          <button
            v-for="id in hotspotIds"
            :key="id"
            v-show="projection[id]?.visible && !hidden.has(id)"
            type="button"
            class="hotspot"
            :class="{ 'is-active': selectedId === id, 'is-hover': hoverId === id }"
            :style="{ left: `${projection[id]?.x ?? 0}px`, top: `${projection[id]?.y ?? 0}px` }"
            :aria-label="`选择部件：${partInfo(id)?.name ?? id}`"
            @mouseenter="hoverId = id"
            @mouseleave="hoverId = null"
            @click="choose(id)"
          >
            <span class="hotspot__pulse" aria-hidden="true" />
            <span class="hotspot__label">{{ partInfo(id)?.name ?? id }}</span>
          </button>
        </template>

        <div class="stage__toolbar" v-if="!failed">
          <button type="button" class="tool" title="重置视角" aria-label="重置视角" @click="resetView">
            <AppIcon name="refresh" :size="15" />
          </button>
          <button
            type="button"
            class="tool"
            :class="{ 'is-on': autoRotate }"
            :aria-pressed="autoRotate"
            title="自动旋转"
            aria-label="自动旋转"
            @click="toggleRotate"
          >
            <AppIcon name="rotate" :size="15" />
          </button>
          <button
            type="button"
            class="tool"
            :class="{ 'is-on': ortho }"
            :aria-pressed="ortho"
            title="正交 / 透视"
            aria-label="切换正交或透视视角"
            @click="toggleProjection"
          >
            <AppIcon name="scan" :size="15" />
          </button>
          <button
            type="button"
            class="tool"
            :class="{ 'is-on': isolated }"
            :aria-pressed="isolated"
            title="隔离选中部件"
            aria-label="隔离选中部件"
            @click="toggleIsolate"
          >
            <AppIcon name="target" :size="15" />
          </button>
        </div>

        <div class="stage__dock" v-if="!failed">
          <div class="dock__row">
            <button type="button" class="dock__btn" @click="toggleExplode">
              <AppIcon :name="explode > 0.5 ? 'layers' : 'expand'" :size="15" />
              {{ explode > 0.5 ? "合拢" : "分解" }}
            </button>
            <div class="dock__slider">
              <label class="visually-hidden" for="explode-range">拆解进度</label>
              <input
                id="explode-range"
                type="range"
                min="0"
                max="100"
                step="1"
                :value="Math.round(explode * 100)"
                @input="setExplode(Number(($event.target as HTMLInputElement).value) / 100)"
              />
              <span class="dock__value mono">{{ explodeLabel }}</span>
            </div>
          </div>
          <p class="dock__hint">拆解按“外壳 → 模组 → 板级 → 细节”四段展开；逆向拖动即还原。</p>
        </div>
      </div>

      <!-- 部件信息 -->
      <aside class="info" aria-live="polite">
        <template v-if="selected">
          <div class="info__head">
            <p class="info__stage">{{ selectedEntry ? stageLabels[selectedEntry.stage] : "" }}</p>
            <h3>{{ selected.name }}</h3>
            <p class="info__summary">{{ selected.summary }}</p>
          </div>

          <div class="info__block">
            <h4>结构作用</h4>
            <p>{{ selected.role }}</p>
          </div>

          <div class="info__block">
            <h4>常见故障表现</h4>
            <ul class="info__tags">
              <li v-for="fault in selected.faults" :key="fault">{{ fault }}</li>
            </ul>
          </div>

          <div class="info__block info__block--warn">
            <h4>拆检注意</h4>
            <ul class="info__list">
              <li v-for="item in selected.cautions" :key="item">{{ item }}</li>
            </ul>
          </div>

          <div class="info__block">
            <h4>常关联配件</h4>
            <p class="info__parts">{{ selected.relatedParts.join(" · ") }}</p>
          </div>

          <div class="info__actions">
            <RouterLink v-if="auth.hasPerm('kb:read')" class="info__link" to="/knowledge">
              <AppIcon name="knowledge" :size="14" /> 去知识库检索
            </RouterLink>
            <span class="info__tags-line">{{ selected.tags.slice(0, 4).join(" / ") }}</span>
          </div>
        </template>

        <template v-else>
          <div class="info__empty">
            <span class="info__empty-icon" aria-hidden="true"><AppIcon name="layers" :size="18" /></span>
            <h3>选择部件查看维修要点</h3>
            <p>在模型上点击，或从左侧清单选择。部件说明包含结构作用、常见故障与拆检注意，不构成故障判定。</p>
          </div>
          <dl class="info__facts">
            <div><dt>当前形态</dt><dd>{{ KINDS.find((item) => item.value === kind)?.label }}</dd></div>
            <div><dt>可拆解部件</dt><dd class="mono">{{ parts.length }}</dd></div>
            <div><dt>模型性质</dt><dd>通用结构示意</dd></div>
          </dl>
          <p class="info__note">
            模型用于讲解拆装顺序与部件关联，不代表任何厂商机型的精确尺寸、螺丝规格或拆机顺序。
          </p>
        </template>
      </aside>
    </div>

    <footer class="viewer__foot">
      <span class="viewer__meta"><AppIcon name="shield" :size="13" />仅作维修沟通与教学使用</span>
      <span class="viewer__meta"><AppIcon name="cpu" :size="13" />WebGL · 按需加载</span>
      <span v-if="isLowPowerDevice()" class="viewer__meta">已按设备性能降低渲染精度</span>
      <AppButton v-if="selected" size="sm" variant="secondary" icon="refresh" @click="resetView">重置视角</AppButton>
    </footer>
  </section>
</template>

<style scoped>
.viewer {
  --stage-bg: #070d0e;
  display: flex;
  flex-direction: column;
  background: var(--color-surface);
  border: var(--border-default);
  border-radius: var(--radius-xl);
  box-shadow: var(--shadow-sm);
  overflow: hidden;
}
.viewer__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-5);
  padding: var(--space-5) var(--space-6);
  border-bottom: var(--border-default);
  flex-wrap: wrap;
}
.viewer__tick { display: inline-block; width: 12px; height: 1px; background: var(--color-primary); }
.viewer__title h2 { margin-top: 4px; font-size: var(--text-xl); letter-spacing: var(--tracking-tight); }
.viewer__sub { margin-top: 4px; color: var(--color-text-tertiary); font-size: var(--text-xs); }
.viewer__order {
  display: inline-block;
  margin-left: 6px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--color-primary-soft);
  color: var(--color-primary);
  font-family: var(--font-mono);
  font-size: 10px;
}
.viewer__switches { display: flex; align-items: center; gap: var(--space-3); }
.viewer__badge {
  padding: 3px 8px;
  border: 1px dashed var(--color-border-strong);
  border-radius: var(--radius-pill);
  color: var(--color-text-tertiary);
  font-size: 10px;
  white-space: nowrap;
}

.viewer__grid {
  display: grid;
  grid-template-columns: 210px minmax(0, 1fr) 304px;
  min-height: 520px;
}
.viewer--compact .viewer__grid { min-height: 420px; }

/* ---------------- 部件清单 ---------------- */
.parts {
  padding: var(--space-4) var(--space-3);
  border-right: var(--border-default);
  background: var(--color-surface-inset);
  overflow-y: auto;
  max-height: 640px;
}
.parts__hint {
  padding: 0 var(--space-2) var(--space-2);
  color: var(--color-text-tertiary);
  font-size: 10px;
  letter-spacing: 0.08em;
  text-transform: uppercase;
}
.parts__group + .parts__group { margin-top: var(--space-4); }
.parts__stage {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 0 var(--space-2) 5px;
  color: var(--color-text-tertiary);
  font-size: 10px;
  font-weight: var(--weight-medium);
}
.parts__stage span {
  display: inline-grid;
  place-items: center;
  width: 14px; height: 14px;
  border-radius: 50%;
  background: var(--color-surface-sunken);
  color: var(--color-text-tertiary);
  font-family: var(--font-mono);
  font-size: 9px;
}
.parts__list { display: flex; flex-direction: column; gap: 1px; }
.parts__row {
  display: flex;
  align-items: center;
  border-radius: var(--radius-sm);
  transition: background-color var(--duration-fast) var(--ease-standard);
}
.parts__row:hover { background: var(--color-surface-sunken); }
.parts__row.is-active { background: var(--color-primary-soft); }
.parts__row.is-hidden .parts__name { color: var(--color-text-disabled); text-decoration: line-through; }
.parts__pick {
  flex: 1;
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 7px var(--space-2);
  border: none;
  background: transparent;
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  text-align: left;
}
.parts__row.is-active .parts__pick { color: var(--color-primary); font-weight: var(--weight-medium); }
.parts__dot { width: 5px; height: 5px; border-radius: 50%; background: var(--color-border-strong); flex: 0 0 auto; }
.parts__row.is-active .parts__dot { background: var(--color-primary); box-shadow: 0 0 0 3px var(--color-primary-soft); }
.parts__name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.parts__eye {
  border: none;
  background: transparent;
  color: var(--color-text-tertiary);
  padding: 5px;
  border-radius: var(--radius-xs);
  opacity: 0;
  line-height: 0;
}
.parts__row:hover .parts__eye, .parts__row.is-hidden .parts__eye { opacity: 1; }
.parts__eye:hover { background: var(--color-surface); color: var(--color-text); }

/* ---------------- 3D 视口 ---------------- */
.stage {
  position: relative;
  min-height: 480px;
  background:
    radial-gradient(120% 90% at 50% 8%, rgba(47, 208, 178, 0.16), transparent 62%),
    linear-gradient(180deg, #0b1415 0%, var(--stage-bg) 100%);
  overflow: hidden;
  touch-action: none;
}
.stage::before {
  content: "";
  position: absolute;
  inset: 0;
  background-image: linear-gradient(rgba(111, 227, 203, 0.055) 1px, transparent 1px),
    linear-gradient(90deg, rgba(111, 227, 203, 0.055) 1px, transparent 1px);
  background-size: 44px 44px;
  mask-image: radial-gradient(ellipse at 50% 45%, #000 0%, transparent 78%);
  pointer-events: none;
}
.stage__canvas { position: absolute; inset: 0; }
.stage__canvas :deep(canvas) { display: block; width: 100% !important; height: 100% !important; outline: none; }
.stage__canvas.is-loading { opacity: 0; }

.stage__loading {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--scene-text-muted);
  font-size: var(--text-xs);
  letter-spacing: 0.04em;
}
.stage__spinner {
  width: 26px; height: 26px;
  border: 2px solid rgba(255, 255, 255, 0.16);
  border-top-color: var(--jade-400);
  border-radius: 50%;
  animation: wxxm-spin 720ms linear infinite;
}
.stage__loading-note {
  margin-top: 2px;
  color: #7f9596;
  font-size: 10px;
  letter-spacing: 0.04em;
}
.stage__fallback {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: var(--space-8);
  color: #c3d3d2;
  text-align: center;
  font-size: var(--text-sm);
}

.stage__toolbar {
  position: absolute;
  top: 12px;
  right: 12px;
  display: flex;
  gap: 6px;
  padding: 4px;
  border-radius: var(--radius-md);
  background: rgba(8, 15, 16, 0.55);
  border: 1px solid rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(10px);
}
.tool {
  display: grid;
  place-items: center;
  width: 30px; height: 30px;
  border: none;
  border-radius: var(--radius-sm);
  background: transparent;
  color: #a3b6b6;
  transition: background-color var(--duration-fast) var(--ease-standard), color var(--duration-fast) var(--ease-standard);
}
.tool:hover { background: rgba(255, 255, 255, 0.1); color: #fff; }
.tool.is-on { background: rgba(47, 208, 178, 0.18); color: var(--jade-300); }

.stage__dock {
  position: absolute;
  left: 12px;
  right: 12px;
  bottom: 12px;
  padding: 10px 14px 9px;
  border-radius: var(--radius-lg);
  background: rgba(8, 15, 16, 0.6);
  border: 1px solid rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(12px);
}
.dock__row { display: flex; align-items: center; gap: 14px; }
.dock__btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 10px;
  border: 1px solid rgba(47, 208, 178, 0.32);
  border-radius: var(--radius-sm);
  background: rgba(47, 208, 178, 0.12);
  color: var(--jade-300);
  font-size: var(--text-xs);
  white-space: nowrap;
}
.dock__btn:hover { background: rgba(47, 208, 178, 0.2); }
.dock__slider { flex: 1; display: flex; align-items: center; gap: 10px; }
.dock__slider input[type="range"] {
  flex: 1;
  appearance: none;
  height: 3px;
  border-radius: var(--radius-pill);
  background: rgba(255, 255, 255, 0.16);
  accent-color: var(--jade-400);
}
.dock__slider input[type="range"]::-webkit-slider-thumb {
  appearance: none;
  width: 13px; height: 13px;
  border-radius: 50%;
  background: var(--jade-300);
  border: 2px solid #071011;
  box-shadow: 0 0 10px rgba(47, 208, 178, 0.8);
  cursor: grab;
}
.dock__value { color: #d7e7e5; font-size: 10px; min-width: 34px; text-align: right; }
.dock__hint { margin-top: 6px; color: #7f9596; font-size: 10px; }

.hotspot {
  position: absolute;
  transform: translate(-50%, -50%);
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 8px 3px 4px;
  border: 1px solid rgba(111, 227, 203, 0.35);
  border-radius: var(--radius-pill);
  background: rgba(6, 20, 19, 0.72);
  color: #d9efec;
  font-size: 10px;
  white-space: nowrap;
  backdrop-filter: blur(6px);
  transition: background-color var(--duration-fast) var(--ease-standard), border-color var(--duration-fast) var(--ease-standard);
  z-index: 2;
}
.hotspot:hover, .hotspot.is-hover { background: rgba(10, 139, 118, 0.85); border-color: var(--jade-300); }
.hotspot.is-active { background: var(--jade-400); border-color: var(--jade-300); color: #04100e; font-weight: var(--weight-semibold); }
.hotspot__pulse {
  width: 6px; height: 6px;
  border-radius: 50%;
  background: currentColor;
  box-shadow: 0 0 0 3px rgba(47, 208, 178, 0.22);
}
.hotspot.is-active .hotspot__pulse { background: #04100e; }

/* ---------------- 信息面板 ---------------- */
.info {
  padding: var(--space-5);
  border-left: var(--border-default);
  overflow-y: auto;
  max-height: 640px;
  background: var(--color-surface);
}
.info__head h3 { margin-top: 2px; font-size: var(--text-lg); }
.info__stage { color: var(--color-primary); font-size: 10px; font-weight: var(--weight-semibold); letter-spacing: 0.1em; }
.info__summary { margin-top: 4px; color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.55; }
.info__block { margin-top: var(--space-4); padding-top: var(--space-3); border-top: 1px solid var(--color-border-subtle); }
.info__block h4 {
  margin-bottom: 4px;
  color: var(--color-text);
  font-size: var(--text-xs);
  font-weight: var(--weight-semibold);
  letter-spacing: 0.02em;
}
.info__block p { color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.6; }
.info__block--warn { border-top-color: var(--color-warning-border); }
.info__block--warn h4 { color: var(--color-warning-strong); }
.info__list { display: flex; flex-direction: column; gap: 4px; }
.info__list li {
  position: relative;
  padding-left: 11px;
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  line-height: 1.55;
}
.info__list li::before {
  content: "";
  position: absolute;
  left: 0; top: 7px;
  width: 4px; height: 4px;
  border-radius: 50%;
  background: var(--color-warning);
  opacity: 0.7;
}
.info__tags { display: flex; flex-wrap: wrap; gap: 5px; }
.info__tags li {
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  background: var(--color-surface-sunken);
  color: var(--color-text-secondary);
  font-size: 10px;
}
.info__parts { color: var(--color-text-secondary); font-size: var(--text-xs); }
.info__actions {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: var(--space-4);
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-border-subtle);
}
.info__link { display: inline-flex; align-items: center; gap: 6px; font-size: var(--text-xs); }
.info__tags-line { color: var(--color-text-tertiary); font-size: 10px; }

.info__empty { text-align: left; }
.info__empty-icon {
  display: grid;
  place-items: center;
  width: 34px; height: 34px;
  margin-bottom: 10px;
  border-radius: var(--radius-md);
  background: var(--color-primary-soft);
  color: var(--color-primary);
}
.info__empty h3 { font-size: var(--text-md); }
.info__empty p { margin-top: 6px; color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.6; }
.info__facts { margin-top: var(--space-4); display: flex; flex-direction: column; gap: 6px; }
.info__facts div { display: flex; justify-content: space-between; gap: var(--space-3); font-size: var(--text-xs); }
.info__facts dt { color: var(--color-text-tertiary); }
.info__facts dd { color: var(--color-text-secondary); }
.info__note {
  margin-top: var(--space-4);
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
  color: var(--color-text-tertiary);
  font-size: 10px;
  line-height: 1.6;
}

.viewer__foot {
  display: flex;
  align-items: center;
  gap: var(--space-4);
  padding: 10px var(--space-6);
  border-top: var(--border-default);
  background: var(--color-surface-inset);
  flex-wrap: wrap;
}
.viewer__meta { display: inline-flex; align-items: center; gap: 5px; color: var(--color-text-tertiary); font-size: 10px; }
.viewer__foot .btn { margin-left: auto; }

@media (max-width: 1280px) {
  .viewer__grid { grid-template-columns: 180px minmax(0, 1fr) 268px; }
}
@media (max-width: 1080px) {
  .viewer__grid { grid-template-columns: 1fr; }
  .parts {
    order: 2;
    max-height: none;
    border-right: none;
    border-top: var(--border-default);
    display: flex;
    gap: var(--space-4);
    overflow-x: auto;
    padding: var(--space-3) var(--space-4);
  }
  .parts__hint { display: none; }
  .parts__group { min-width: 180px; }
  .stage { min-height: 420px; }
  .info { order: 3; border-left: none; border-top: var(--border-default); max-height: none; }
}
@media (max-width: 640px) {
  .viewer__head { padding: var(--space-4); }
  .viewer__title h2 { font-size: var(--text-lg); }
  .stage { min-height: 360px; }
  .stage__dock { left: 8px; right: 8px; bottom: 8px; padding: 8px 10px; }
  .dock__hint { display: none; }
  .stage__toolbar { top: 8px; right: 8px; }
  .hotspot__label { display: none; }
  .hotspot { padding: 4px; }
}
</style>
