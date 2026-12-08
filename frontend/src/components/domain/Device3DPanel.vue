<script setup lang="ts">
import { getAssetNoticeName } from "../../three/assetRelease";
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
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from "vue";
import { RouterLink } from "vue-router";
import { deviceAssetCredits, PART_INDEX, partInfo } from "@/three/catalog3d";
import { deviceKindLabel, type DeviceKind } from "@/utils/deviceKind";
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
    deviceKind: DeviceKind;
    orderId?: number | null;
    /** 紧凑模式：用于列表页弹窗，降低视口高度。 */
    compact?: boolean;
    catalogPreview?: boolean;
    /** 工单当前状态由后端提供，录入按钮仅在诊断阶段显示。 */
    orderStatus?: number | null;
    /** 已提交的故障现象（用于标注"本单诊断提及"，关键词匹配，不是结论）。 */
    diagnosisResult?: string | null;
    /** 本单已标记的故障部件 id（服务端真相，双向同步）。 */
    faultParts?: string[];
  }>(),
  {
    brand: "", model: "", orderId: null, compact: false, catalogPreview: false,
    orderStatus: null, diagnosisResult: null, faultParts: () => []
  }
);

const emit = defineEmits<{
  /** 请求把部件要点送进诊断草稿（父组件负责切分区与预填）。 */
  draft: [payload: { source: string; text: string; componentIds: string[] }];
  /** 请求打开助手并预填问题。 */
  assist: [question: string];
  /** 标记 / 取消标记故障部件（父组件负责调接口，结果由 `faultParts` 回传）。 */
  toggleFaultPart: [payload: { partId: string; partName: string; deviceKind: string }];
}>();

const ui = useUiStore();
const auth = useAuthStore();
const host = ref<HTMLElement | null>(null);
const scene = shallowRef<DeviceScene | null>(null);
const kind = computed(() => props.deviceKind);
const selectedId = ref<string | null>(null);
const hoverId = ref<string | null>(null);
const explode = ref(0);
const loading = ref(true);
const failed = ref<string | null>(null);
const assetLoaded = ref(false);
const isolated = ref(false);
const autoRotate = ref(false);
const ortho = ref(false);
const projection = ref<Record<string, ScreenPoint>>({});
const hidden = ref<Set<string>>(new Set());
const inspectionHidden = new Set<string>();
const assetNotice = `${import.meta.env.BASE_URL}assets/repair-models/${getAssetNoticeName()}`;

const kindLabel = computed(() => deviceKindLabel(kind.value));
const canDraft = computed(() => !!props.orderId && auth.hasPerm("diagnosis:write"));
const canAskAssistant = computed(() => !!props.orderId && auth.hasPerm("assistant:use"));
const canMarkPart = computed(() =>
  !!props.orderId && props.orderStatus === 20 && auth.hasPerm("diagnosis:write")
);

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

/* ------------------------------ 部件树：搜索与状态 ------------------------------ */

const search = ref("");
const faultSet = computed(() => new Set(props.faultParts ?? []));
const markedParts = computed(() => parts.value.filter((part) => faultSet.value.has(part.id)));
const isFiltering = computed(() => search.value.trim().length > 0);

/** 命中搜索的部件 id（名称 + 语义标签 + 常见故障一起搜，技师怎么说都能找到）。 */
const matchedIds = computed(() => {
  const keyword = search.value.trim().toLowerCase();
  if (!keyword) {
    return null;
  }
  const out = new Set<string>();
  for (const part of parts.value) {
    const info = partInfo(part.id);
    const haystack = [part.name, info?.summary, info?.role, ...(info?.faults ?? []), ...(info?.tags ?? [])]
      .filter(Boolean)
      .join(" ")
      .toLowerCase();
    if (haystack.includes(keyword)) {
      out.add(part.id);
    }
  }
  return out;
});

/** 可见部件（按搜索过滤；不重建结构，只隐藏行）。 */
function visibleParts(stage: number): typeof parts.value {
  const list = stages.value[stage] ?? [];
  if (!matchedIds.value) {
    return list;
  }
  return list.filter((part) => matchedIds.value?.has(part.id));
}

const visibleCount = computed(() =>
  [1, 2, 3, 4].reduce((sum, stage) => sum + visibleParts(stage).length, 0)
);

/**
 * 本单诊断是否"提及"该部件（关键词匹配）。
 *
 * <p>刻意只做"提及"标注，不叫"故障判定"：诊断结论是技师写的文字，
 * 系统只能看出有没有出现这个词，看不出是不是在说这个部件坏了。
 */
function mentionedInDiagnosis(partId: string): boolean {
  const text = props.diagnosisResult;
  if (!text) {
    return false;
  }
  const info = partInfo(partId);
  if (!info) {
    return false;
  }
  const haystack = text.toLowerCase();
  return [info.name, ...(info.tags ?? [])].some((token) => token && haystack.includes(token.toLowerCase()));
}

/** 部件状态标记（只用真实数据：已标记故障 / 诊断提及 / 已隐藏）。 */
function partMarks(partId: string): string[] {
  const marks: string[] = [];
  if (faultSet.value.has(partId)) {
    marks.push("故障");
  }
  if (mentionedInDiagnosis(partId)) {
    marks.push("诊断提及");
  }
  if (hidden.value.has(partId)) {
    marks.push("已隐藏");
  }
  return marks;
}

/** 视口内只保留 3 个关键热点，避免"贴满标签"挡住模型。 */
const hotspotIds = computed(() => parts.value.slice(0, 3).map((part) => part.id));

const deviceLabel = computed(() => `${props.brand} ${props.model}`.trim() || "未登记设备");

async function boot(): Promise<void> {
  if (!host.value) {
    return;
  }
  try {
    // three 只在真正进入设备分区时下载，列表页不承担 3D 开销
    const { DeviceScene: Scene } = await import("@/three/DeviceScene");
    if (!host.value) {
      return;
    }
    scene.value = new Scene(host.value, kind.value, isLowPowerDevice(), {
      onReady: (source) => {
        assetLoaded.value = source === "asset";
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
        if (partId !== selectedId.value) restoreInspection();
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
  } catch {
    loading.value = false;
    failed.value = "三维视图暂不可用。可通过部件清单继续查看和记录。";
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

watch(kind, (value) => {
  inspectionHidden.clear();
  selectedId.value = null;
  explode.value = 0;
  isolated.value = false;
  hidden.value = new Set();
  projection.value = {};
  if (scene.value) {
    loading.value = true;
    assetLoaded.value = false;
    scene.value.setKind(value);
  }
});

function restoreInspection(): void {
  if (!inspectionHidden.size) return;
  const next = new Set(hidden.value);
  for (const id of inspectionHidden) {
    next.delete(id);
    scene.value?.setPartVisible(id, true);
  }
  inspectionHidden.clear();
  hidden.value = next;
}

function choose(partId: string): void {
  restoreInspection();
  if (selectedId.value === partId) {
    selectedId.value = null;
    scene.value?.select(null, false);
    return;
  }
  selectedId.value = partId;
  if (assetLoaded.value && explode.value === 0 && parts.value.find((part) => part.id === partId)?.stage !== 1) {
    explode.value = 1;
    scene.value?.setExplode(1, false, false);
  }
  scene.value?.select(partId, false);
  if (assetLoaded.value && kind.value === "TABLET" && partId === "mainboard") {
    const next = new Set(hidden.value);
    next.delete(partId);
    scene.value?.setPartVisible(partId, true);
    for (const part of parts.value) {
      if (part.id === partId || next.has(part.id)) continue;
      inspectionHidden.add(part.id);
      next.add(part.id);
      scene.value?.setPartVisible(part.id, false);
    }
    hidden.value = next;
    scene.value?.resetView("back");
    return;
  }
  scene.value?.focus(partId);
}

function setExplode(value: number, animate = true): void {
  restoreInspection();
  explode.value = value;
  scene.value?.setExplode(value, animate);
}

function toggleExplode(): void {
  setExplode(explode.value > 0.5 ? 0 : 1);
}

function resetView(): void {
  restoreInspection();
  scene.value?.setExplode(0, false, false);
  scene.value?.resetView("iso");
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
  autoRotate.value = scene.value?.setAutoRotate(!autoRotate.value) ?? false;
}

function toggleProjection(): void {
  ortho.value = scene.value?.toggleProjection() ?? false;
}

function toggleVisibility(partId: string): void {
  inspectionHidden.delete(partId);
  const next = new Set(hidden.value);
  if (next.has(partId)) {
    next.delete(partId);
  } else {
    next.add(partId);
  }
  hidden.value = next;
  scene.value?.setPartVisible(partId, !next.has(partId));
}

/* ------------------------------ 工具栏动作 ------------------------------ */

/** 前视 / 后视（对比"外壳装回后"与"内部朝向"用）。 */
function viewFrom(preset: "front" | "back"): void {
  scene.value?.resetView(preset);
}

/** 显示全部：一次清掉隐藏与隔离，回到"完整设备"状态。 */
function showAll(): void {
  inspectionHidden.clear();
  const ids = new Set(hidden.value);
  hidden.value = new Set();
  for (const partId of ids) {
    scene.value?.setPartVisible(partId, true);
  }
  isolated.value = false;
  scene.value?.isolate(null);
  ui.pushToast("info", "已显示全部部件", "隐藏与隔离开关已复位。");
}

const viewerEl = ref<HTMLElement | null>(null);

/**
 * 全屏：浏览器原生 Fullscreen API。
 *
 * <p>不用自定义"伪全屏"遮罩：伪全屏拿不到真全屏的键盘行为与 ESC 退出，
 * 在演示与投屏时反而更难用。
 */
async function toggleFullscreen(): Promise<void> {
  try {
    if (document.fullscreenElement) {
      await document.exitFullscreen();
      return;
    }
    await viewerEl.value?.requestFullscreen();
  } catch {
    ui.pushToast("info", "无法进入全屏", "当前浏览器或窗口模式不允许全屏。");
  }
}

/** 拆解进度按"四段"跳转（比拖滑块更容易精确到某个阶段）。 */
function jumpStage(stage: number): void {
  const value = Math.min(1, Math.max(0, (stage - 0.001) / 4));
  setExplode(value);
}

const currentStage = computed(() => {
  if (explode.value <= 0.001) return 0;
  return Math.min(4, Math.max(1, Math.ceil(explode.value * 4)));
});

/* ------------------------------ 业务联动 ------------------------------ */

/** 标记 / 取消标记故障部件（父组件调接口后回传 `faultParts`）。 */
function toggleFault(partId: string): void {
  if (!canMarkPart.value) return;
  const info = partInfo(partId);
  emit("toggleFaultPart", {
    partId,
    partName: info?.name ?? partId,
    deviceKind: kind.value
  });
}

/** 把当前部件的要点带进诊断草稿（只预填，不提交）。 */
function draftFromSelected(): void {
  const info = selected.value;
  if (!info || !canDraft.value) {
    return;
  }
  const text = [
    `故障部件：${info.name}`,
    `结构作用：${info.role}`,
    `常见表现：${info.faults.join(" / ")}`,
    "待确认："
  ].join("\n");
  emit("draft", { source: "3d-part", text, componentIds: [info.id] });
}

/** 带着部件上下文去问助手（不自动发送）。 */
function askAssistant(): void {
  const info = selected.value;
  if (!info || !canAskAssistant.value) {
    return;
  }
  emit("assist", `设备：${deviceLabel.value}。故障部件：${info.name}。常见表现：${info.faults.join("、")}。请给出排查顺序与拆检注意。`);
}

const explodeLabel = computed(() => `${Math.round(explode.value * 100)}%`);
</script>

<template>
  <section ref="viewerEl" class="viewer" :class="{ 'viewer--compact': compact }" aria-label="设备三维结构" :data-device-kind="kind">
    <header class="viewer__head">
      <div class="viewer__title">
        <p class="eyebrow"><span class="viewer__tick" aria-hidden="true" />设备结构 · 3D</p>
        <h2>设备结构拆解</h2>
        <p class="viewer__sub">
          {{ deviceLabel }}
          <template v-if="markedParts.length"> · 已标记 {{ markedParts.length }} 个故障部件</template>
          <span v-if="orderId" class="viewer__order">关联工单 #{{ orderId }}</span>
        </p>
      </div>
      <div class="viewer__switches">
        <span class="viewer__kind">{{ kindLabel }}</span>
        <span class="viewer__badge" :data-asset-source="assetLoaded ? 'glb' : 'parts'">通用结构示意，部件布局以实际设备为准。</span>
        <span v-if="catalogPreview" class="viewer__kind">档案类型待确认，当前按型号目录预览。</span>
        <span v-if="assetLoaded" class="viewer__kind">
          改编自
          <template v-for="source in deviceAssetCredits[kind].sources" :key="source.url">
            <a :href="source.url" target="_blank" rel="noopener">{{ source.label }}</a> ·
          </template>
          <a :href="deviceAssetCredits[kind].license.url" target="_blank" rel="noopener">{{ deviceAssetCredits[kind].license.label }}</a>
          · <a :href="assetNotice" target="_blank" rel="noopener">KiCad 元器件与资产许可</a>
        </span>
      </div>
    </header>

    <div class="viewer__grid">
      <!-- 部件清单 -->
      <aside class="parts" aria-label="部件清单">
        <div class="parts__search">
          <label class="visually-hidden" for="part-search">搜索部件</label>
          <input
            id="part-search"
            v-model="search"
            type="search"
            placeholder="搜索部件或故障现象，如「花屏」"
            autocomplete="off"
          />
          <span v-if="isFiltering" class="parts__count">{{ visibleCount }} / {{ parts.length }}</span>
        </div>
        <p v-if="markedParts.length" class="parts__faults">
          <span class="parts__faults-label">本单故障</span>
          <button
            v-for="part in markedParts"
            :key="part.id"
            type="button"
            class="parts__fault-chip"
            @click="choose(part.id)"
          >{{ part.name }}</button>
        </p>
        <div v-for="stage in [1, 2, 3, 4]" :key="stage" class="parts__group">
          <p class="parts__stage"><span>{{ stage }}</span>{{ stageLabels[stage] }}</p>
          <div class="parts__list">
            <div
              v-for="part in visibleParts(stage)"
              :key="part.id"
              class="parts__row"
              :class="{
                'is-active': selectedId === part.id,
                'is-hidden': hidden.has(part.id),
                'is-fault': faultSet.has(part.id)
              }"
            >
              <button type="button" class="parts__pick" :aria-pressed="selectedId === part.id" @click="choose(part.id)">
                <span class="parts__dot" aria-hidden="true" />
                <span class="parts__name">{{ part.name }}</span>
                <span v-for="mark in partMarks(part.id)" :key="mark" class="parts__mark" :data-mark="mark">{{ mark }}</span>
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
          <p v-if="isFiltering && visibleParts(stage).length === 0" class="parts__none">本组无匹配部件</p>
        </div>
        <p v-if="isFiltering && visibleCount === 0" class="parts__none">
          没有匹配的部件。试试「屏幕」「电池」「充电」这类词。
        </p>
      </aside>

      <!-- 3D 视口 -->
      <div class="stage">
        <div ref="host" class="stage__canvas" :class="{ 'is-loading': loading }" />

        <div v-if="loading" class="stage__loading" role="status">
          <span class="stage__spinner" aria-hidden="true" />
          <p>正在加载结构模型…</p>
          <span class="model-progress" aria-hidden="true">
            <span class="model-progress__bar model-progress__bar--indeterminate" />
          </span>
        </div>

        <div v-if="failed" class="stage__fallback" role="alert">
          <AppIcon name="info" :size="18" />
          <p>{{ failed }}</p>
        </div>

        <!-- 热点：由 3D 投影驱动，随相机变化 -->
        <template v-if="!loading && !failed && !isolated">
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
          <button type="button" class="tool" title="前视图" aria-label="前视图" @click="viewFrom('front')">
            <AppIcon name="monitor" :size="15" />
          </button>
          <button type="button" class="tool" title="后视图" aria-label="后视图" @click="viewFrom('back')">
            <AppIcon name="layers" :size="15" />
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
          <button type="button" class="tool" title="显示全部" aria-label="显示全部部件" @click="showAll">
            <AppIcon name="grid" :size="15" />
          </button>
          <button type="button" class="tool" title="全屏" aria-label="全屏" @click="toggleFullscreen">
            <AppIcon name="expand" :size="15" />
          </button>
        </div>

        <div class="stage__dock" v-if="!failed">
          <div class="dock__stages" role="group" aria-label="拆解阶段">
            <button
              v-for="stage in [1, 2, 3, 4]"
              :key="stage"
              type="button"
              class="dock__stage"
              :class="{ 'is-on': currentStage >= stage }"
              :aria-pressed="currentStage >= stage"
              @click="jumpStage(stage)"
            >
              <span class="dock__stage-no">{{ stage }}</span>{{ stageLabels[stage] }}
            </button>
          </div>
          <div class="dock__row">
            <button type="button" class="dock__btn" @click="toggleExplode">
              <AppIcon :name="explode > 0.5 ? 'layers' : 'expand'" :size="15" />
              {{ explode > 0.5 ? "还原" : "拆解" }}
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
                :aria-valuetext="`${explodeLabel}（第 ${currentStage} 阶段）`"
                @input="setExplode(Number(($event.target as HTMLInputElement).value) / 100, false)"
              />
              <span class="dock__value mono">{{ explodeLabel }}</span>
            </div>
          </div>
          <p class="dock__hint">按"外壳 → 模组 → 板级 → 细节"四段展开，点阶段可直接跳到该层。</p>
        </div>
      </div>

      <!-- 部件信息 -->
      <aside class="info" aria-live="polite">
        <template v-if="selected">
          <div class="info__head">
            <p class="info__stage">{{ selectedEntry ? stageLabels[selectedEntry.stage] : "" }}</p>
            <h3>{{ selected.name }}</h3>
            <p class="info__summary">{{ selected.summary }}</p>
            <p v-if="faultSet.has(selected.id)" class="info__flag">已标记为本单故障部件</p>
          </div>

          <div class="info__block">
            <h4>结构说明</h4>
            <p>{{ selected.role }}</p>
          </div>

          <div class="info__block">
            <h4>常见故障</h4>
            <ul class="info__tags">
              <li v-for="fault in selected.faults" :key="fault">{{ fault }}</li>
            </ul>
          </div>

          <div v-if="orderId && diagnosisResult" class="info__block">
            <h4>诊断记录</h4>
            <p v-if="mentionedInDiagnosis(selected.id)" class="info__hit">
              本单已提交的故障现象提到了该部件或相关关键词。
            </p>
            <p v-else class="info__muted">已提交的故障现象未提及该部件。</p>
          </div>

          <div class="info__block info__block--warn">
            <h4>维修注意</h4>
            <ul class="info__list">
              <li v-for="item in selected.cautions" :key="item">{{ item }}</li>
            </ul>
          </div>

          <div class="info__block">
            <h4>相关配件类别</h4>
            <p class="info__parts">
              <template v-if="auth.hasPerm('part:read')">
                <RouterLink v-for="name in selected.relatedParts" :key="name"
                  :to="{ name: 'parts', query: { keyword: name } }">{{ name }}</RouterLink>
              </template>
              <template v-else>{{ selected.relatedParts.join(" · ") }}</template>
            </p>
            <p class="info__muted">选件前请核对机型与配件规格。</p>
          </div>

          <div v-if="orderId" class="info__block">
            <h4>当前工单</h4>
            <p v-if="faultSet.has(selected.id)" class="info__hit">
              已记录为故障位置，诊断、质检与交付会读到这条记录。
            </p>
            <p v-else class="info__muted">尚未记录为本单故障部件。</p>
            <button
              v-if="canMarkPart"
              type="button"
              class="info__mark"
              :class="{ 'is-on': faultSet.has(selected.id) }"
              @click="toggleFault(selected.id)"
            >
              {{ faultSet.has(selected.id) ? "取消故障标记" : "标记为故障部件" }}
            </button>
            <p v-else-if="orderId && orderStatus === 20 && auth.hasPerm('diagnosis:write')" class="info__muted">
              当前型号未匹配部件目录，可先在诊断草稿记录检查结果。
            </p>
          </div>

          <div v-if="orderId" class="info__block">
            <h4>历史维修</h4>
            <p class="info__muted">
              同一设备的历史维修与质保记录在「售后」分区按设备查询，本页不重复展示。
            </p>
          </div>

          <div class="info__actions">
            <button v-if="canDraft" type="button" class="info__link" @click="draftFromSelected">生成诊断草稿</button>
            <button v-if="canAskAssistant" type="button" class="info__link" @click="askAssistant">问助手</button>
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
            <div><dt>当前形态</dt><dd>{{ kindLabel }}</dd></div>
            <div><dt>可拆解部件</dt><dd class="mono">{{ parts.length }}</dd></div>
            <div><dt>已标记故障</dt><dd class="mono">{{ markedParts.length }}</dd></div>
          </dl>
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
.viewer__switches { display: flex; flex-wrap: wrap; align-items: center; gap: var(--space-3); }
.viewer__kind { color: var(--color-text-secondary); font-size: var(--text-xs); white-space: nowrap; }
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
.viewer--compact .viewer__grid {
  grid-template-columns: minmax(132px, 1fr) minmax(0, 3fr) minmax(168px, 1.3fr);
  min-height: 420px;
}

/* ---------------- 部件清单 ---------------- */
.parts {
  padding: var(--space-4) var(--space-3);
  border-right: var(--border-default);
  background: var(--color-surface-inset);
  overflow-y: auto;
  max-height: 640px;
}
.parts__search {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 0 var(--space-2) var(--space-3);
}
.parts__search input {
  flex: 1 1 auto;
  min-width: 0;
  padding: 6px 8px;
  border: var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--color-surface);
  color: var(--color-text);
  font-size: var(--text-xs);
}
.parts__search input:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 1px; }
.parts__count { color: var(--color-text-tertiary); font-size: 10px; white-space: nowrap; }
.parts__faults {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  margin: 0 var(--space-2) var(--space-3);
  padding: var(--space-2);
  border: 1px solid var(--color-danger-border, #f0c2c2);
  border-radius: var(--radius-xs);
  background: var(--color-danger-soft, #fdf1f1);
}
.parts__faults-label { color: var(--color-danger, #d64545); font-size: 10px; }
.parts__fault-chip {
  border: none;
  background: none;
  padding: 0 2px;
  color: var(--color-danger, #d64545);
  font-size: 10px;
  text-decoration: underline;
  cursor: pointer;
}
.parts__row.is-fault .parts__name { color: var(--color-danger, #d64545); }
.parts__mark {
  margin-left: 4px;
  padding: 0 4px;
  border-radius: 3px;
  background: var(--color-surface-sunken);
  color: var(--color-text-tertiary);
  font-size: 9px;
  white-space: nowrap;
}
.parts__mark[data-mark="故障"] { background: var(--color-danger-soft, #fdf1f1); color: var(--color-danger, #d64545); }
.parts__mark[data-mark="诊断提及"] { background: var(--color-info-soft, #eef4fb); color: var(--color-info, #2b6cb0); }
.parts__none { padding: 2px var(--space-2) 6px; color: var(--color-text-tertiary); font-size: 10px; }
.dock__stages { display: flex; flex-wrap: wrap; gap: 4px; margin-bottom: 6px; }
.dock__stage {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 7px;
  border: 1px solid rgba(255, 255, 255, 0.14);
  border-radius: 999px;
  background: transparent;
  color: #93a9aa;
  font-size: 10px;
  cursor: pointer;
}
.dock__stage.is-on { border-color: rgba(120, 220, 210, 0.5); color: #d7f5f1; }
.dock__stage-no {
  display: inline-grid;
  place-items: center;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.12);
  font-size: 9px;
}
.info__flag {
  margin-top: 6px;
  padding: 2px 6px;
  border-radius: 3px;
  background: var(--color-danger-soft, #fdf1f1);
  color: var(--color-danger, #d64545);
  font-size: 10px;
  display: inline-block;
}
.info__hit { color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.6; }
.info__muted { color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.6; }
.info__mark {
  margin-top: 6px;
  padding: 5px 10px;
  border: 1px solid var(--color-danger-border, #f0c2c2);
  border-radius: var(--radius-xs);
  background: var(--color-surface);
  color: var(--color-danger, #d64545);
  font-size: var(--text-xs);
  cursor: pointer;
}
.info__mark.is-on { border-color: var(--color-border-strong); color: var(--color-text-secondary); }
.parts__hint {
  padding: 0 var(--space-2) var(--space-2);
  color: var(--color-text-tertiary);
  font-size: 10px;
  letter-spacing: 0.08em;text-transform: uppercase;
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
  display: grid;
  grid-template-rows: minmax(0, 1fr) auto;
  min-height: 480px;
  background: var(--device-stage-backdrop);
  overflow: hidden;
  touch-action: none;
}
.stage__canvas { position: relative; min-height: 0; }
.stage__canvas :deep(canvas) { position: absolute; inset: 0; display: block; width: 100% !important; height: 100% !important; outline: none; }
.stage__canvas.is-loading { opacity: 0; }

.stage__loading {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--device-stage-ink);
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
.stage__fallback {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: var(--space-8);
  color: var(--device-stage-ink);
  text-align: center;
  font-size: var(--text-sm);
}

.stage__toolbar {
  position: absolute;
  top: 12px;
  right: 12px;
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  max-width: calc(100% - var(--space-6));
  gap: 6px;
  padding: 4px;
  border-radius: var(--radius-md);
  background: var(--device-stage-controls);
  border: 1px solid rgba(255, 255, 255, 0.1);
}
.tool {
  display: grid;
  place-items: center;
  width: 30px; height: 30px;
  border: none;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--device-stage-control-text);
  transition: background-color var(--duration-fast) var(--ease-standard), color var(--duration-fast) var(--ease-standard);
}
.tool:hover { background: rgba(255, 255, 255, 0.1); color: #fff; }
.tool.is-on { background: rgba(47, 208, 178, 0.18); color: var(--jade-300); }

.stage__dock {
  grid-row: 2;
  margin: 0 var(--space-3) var(--space-3);
  padding: 10px 14px 9px;
  border-radius: var(--radius-lg);
  background: var(--device-stage-controls);
  border: 1px solid rgba(255, 255, 255, 0.1);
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
  padding: var(--space-1);
  border: 1px solid rgba(111, 227, 203, 0.35);
  border-radius: var(--radius-pill);
  background: var(--device-stage-controls);
  color: #d9efec;
  font-size: 10px;
  white-space: nowrap;
  transition: background-color var(--duration-fast) var(--ease-standard), border-color var(--duration-fast) var(--ease-standard);
  z-index: 2;
}
.hotspot__label {
  display: none;
  position: absolute;
  top: calc(100% + var(--space-1));
  left: 50%;
  transform: translateX(-50%);
  padding: var(--space-1) var(--space-2);
  border-radius: var(--radius-sm);
  color: var(--device-stage-control-text);
  background: var(--device-stage-controls);
}
.hotspot:hover .hotspot__label,
.hotspot:focus-visible .hotspot__label { display: inline; }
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
.info__parts { display: flex; flex-wrap: wrap; gap: var(--space-2); color: var(--color-text-secondary); font-size: var(--text-xs); }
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
  .viewer__grid,
  .viewer--compact .viewer__grid { grid-template-columns: 1fr; }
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
  .stage { display: flex; flex-direction: column; min-height: 360px; }
  .stage__canvas { position: relative; flex: 1; min-height: 360px; }
  .stage__dock {
    position: static;
    margin: 0 var(--space-2) var(--space-2);
    padding: var(--space-2) var(--space-3);
  }
  .dock__hint { display: none; }
  .stage__toolbar { top: 8px; right: 8px; }
  .hotspot__label { display: none; }
  .hotspot { padding: 4px; }
}
</style>
