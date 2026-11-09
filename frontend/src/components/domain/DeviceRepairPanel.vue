<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { RouterLink } from "vue-router";
import { knowledgeApi, type KnowledgeOrderSuggestion } from "@/api/knowledge";
import { errorMessage } from "@/api/errors";
import { describeDeviceGraphGap, matchDeviceFamily } from "@/device-graph/catalog";
import type { DeviceComponent } from "@/device-graph/types";
import AppButton from "@/components/ui/AppButton.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import DeviceDiagram from "@/components/domain/DeviceDiagram.vue";

/**
 * 工单内的设备结构诊断区（`P6` / 6.5、6.6、6.7）。
 *
 * <p><b>边界</b>：本组件只做三件事——展示结构图、按部件检索现有知识库、生成**可编辑草稿**。
 * 它**不**判定故障、不判保修、不改报价、不扣库存、不改质检、不关单；
 * 正式诊断仍由技师在「诊断」分区审阅并提交（`POST /orders/{id}/diagnoses`）。
 *
 * <p><b>复用</b>：知识检索直接调 P4 的 `suggestForOrder`（同一个检索服务、同一套引用），
 * 助手入口只是把问题预填给 P5 面板；**没有**第二套向量检索或第二个聊天引擎。
 */
const props = defineProps<{
  orderId: number;
  device: { brand: string; model: string; sn?: string };
  canRead: boolean;
  canAssist: boolean;
  canDiagnose: boolean;
}>();

const emit = defineEmits<{
  /** 请求把草稿送进诊断表单（父组件负责切换分区并预填）。 */
  draft: [payload: { source: string; text: string; componentIds: string[] }];
  /** 请求打开智能助手并预填问题。 */
  assist: [question: string];
}>();

const match = computed(() => matchDeviceFamily(props.device.brand, props.device.model));
/** 没有结构图时的**具体原因**（平板/手表/未知分别说明，而不是一句"不支持"）。 */
const gap = computed(() => describeDeviceGraphGap(props.device.brand, props.device.model));
const viewId = ref<string>("");
const selected = ref<string[]>([]);

// 知识检索状态必须先声明：下面的 watch 是 immediate 的，引用尚未初始化的 ref 会抛 TDZ。
const knowledge = ref<KnowledgeOrderSuggestion | null>(null);
const knowledgeLoading = ref(false);
const knowledgeError = ref<string | null>(null);

watch(
  match,
  (value) => {
    viewId.value = value?.defaultViewId ?? "";
    selected.value = [];
    knowledge.value = null;
    knowledgeError.value = null;
  },
  { immediate: true }
);

const selectedComponents = computed<DeviceComponent[]>(() => {
  if (!match.value) {
    return [];
  }
  const all = match.value.family.views.flatMap((view) => view.components);
  return selected.value
    .map((id) => all.find((component) => component.id === id))
    .filter((component): component is DeviceComponent => !!component);
});

const deviceLabel = computed(() => `${props.device.brand} ${props.device.model}`.trim());

// ---------------------------------------------------------------- 知识检索
const hits = computed(() => knowledge.value?.search.hits ?? []);

function buildQuery(): string {
  const parts = [deviceLabel.value];
  const names = selectedComponents.value.map((component) => component.name);
  const tags = selectedComponents.value.flatMap((component) => component.knowledgeTags.slice(0, 4));
  parts.push(...names, ...tags);
  if (selectedComponents.value.length === 0) {
    parts.push("常见故障", "拆装");
  }
  return parts.filter(Boolean).join(" ");
}

async function searchKnowledge(): Promise<void> {
  if (!props.canRead || knowledgeLoading.value) {
    return;
  }
  knowledgeLoading.value = true;
  knowledgeError.value = null;
  try {
    knowledge.value = await knowledgeApi.suggestForOrder(props.orderId, {
      q: buildQuery(),
      topK: 6,
      applyScope: true
    });
  } catch (ex) {
    knowledgeError.value = errorMessage(ex);
  } finally {
    knowledgeLoading.value = false;
  }
}

// ---------------------------------------------------------------- 草稿与助手
const draftText = computed(() => {
  const lines: string[] = [];
  lines.push(`设备：${deviceLabel.value}`);
  const names = selectedComponents.value.map((component) => component.name);
  lines.push(`结构图定位（疑似部位，未确认）：${names.length ? names.join("、") : "未选择"}`);
  const categories = Array.from(new Set(selectedComponents.value.flatMap((component) => component.faultCategories)));
  if (categories.length) {
    lines.push(`候选故障方向：${categories.join(" / ")}`);
  }
  const references = hits.value.slice(0, 3).map((hit) => {
    const where = [hit.sectionPath, hit.pageNo ? `第 ${hit.pageNo} 页` : null].filter(Boolean).join(" · ");
    return `- 《${hit.title}》${where ? `（${where}）` : ""}`;
  });
  if (references.length) {
    lines.push("参考资料：");
    lines.push(...references);
  }
  lines.push("说明：以上为结构图与知识检索得到的候选方向，需人工检查确认后才能作为正式诊断。");
  return lines.join("\n");
});

function handoffDraft(): void {
  emit("draft", {
    source: "device-graph",
    text: draftText.value,
    componentIds: selected.value
  });
}

function askAssistant(): void {
  const names = selectedComponents.value.map((component) => component.name);
  const question = names.length
    ? `设备是 ${deviceLabel.value}，结构图定位到「${names.join("、")}」。请结合知识库资料，分析可能原因、排查顺序与拆装注意事项。`
    : `设备是 ${deviceLabel.value}，目前故障描述见工单。请结合知识库资料给出排查思路。`;
  emit("assist", question);
}
</script>

<template>
  <section class="device-panel" aria-label="设备结构诊断">
    <header class="device-panel__head">
      <div>
        <h2>设备结构诊断</h2>
        <p>
          按 {{ deviceLabel }} 匹配到
          <strong v-if="match">{{ match.family.label }}</strong>
          <strong v-else>未知结构族</strong>
          <span v-if="match" class="muted">（{{ match.matchedOn }}）</span>
        </p>
      </div>
      <span v-if="match" class="device-panel__badge">{{ match.family.modelFamily }}</span>
    </header>

    <div v-if="!match" class="device-panel__unsupported">
      <EmptyState title="该机型暂无结构图" :description="gap.reason" />
      <p class="muted">
        已支持：智能手机（iPhone / Mate / Xiaomi / OPPO / vivo 等）、笔记本电脑（MacBook / ThinkPad / XPS 等）。
        平板、手表与未识别设备一律显示"暂无结构图"——<strong>不会</strong>用同品牌的手机图代替，
        因为那会让技师按错误的部件位置排查。新增结构族需要同时提供可交互 SVG 与部件坐标。
      </p>
    </div>

    <div v-else class="device-panel__grid">
      <div class="device-panel__diagram">
        <DeviceDiagram v-model:view-id="viewId" v-model:selected="selected" :match="match" />
      </div>

      <aside class="device-panel__side" aria-label="部件详情与动作">
        <div v-if="selectedComponents.length === 0" class="device-panel__hint">
          <p class="device-panel__hint-title">点击图中高亮区域选择部件</p>
          <p class="muted">
            可多选。选择后会带入该部件的检索方向（例如"充电接口 → 不充电 / 接触不良"），
            但这些只是<strong>候选方向</strong>，不代表已经确认故障。
          </p>
        </div>

        <div v-else class="device-panel__details">
          <article v-for="component in selectedComponents" :key="component.id" class="component">
            <header>
              <h3>{{ component.name }}</h3>
              <button type="button" class="component__remove" :aria-label="`取消选择 ${component.name}`" @click="selected = selected.filter((id) => id !== component.id)">
                ×
              </button>
            </header>
            <p>{{ component.description }}</p>
            <p class="component__tags">
              <span v-for="tag in component.knowledgeTags" :key="tag" class="tag">{{ tag }}</span>
            </p>
            <p class="component__cats">
              故障方向：<span v-for="category in component.faultCategories" :key="category" class="cat">{{ category }}</span>
            </p>
          </article>
        </div>

        <div class="device-panel__actions">
          <AppButton v-if="canRead" variant="secondary" size="sm" :loading="knowledgeLoading" @click="searchKnowledge">
            检索所选部件资料
          </AppButton>
          <AppButton v-if="canAssist" variant="ghost" size="sm" @click="askAssistant">打开智能助手</AppButton>
          <AppButton v-if="canDiagnose" variant="primary" size="sm" :disabled="selectedComponents.length === 0" @click="handoffDraft">
            生成诊断草稿
          </AppButton>
        </div>
        <p v-if="!canDiagnose" class="muted">
          当前账号没有诊断写权限：可以查看结构图与资料，但不能生成正式诊断。
        </p>

        <section v-if="knowledge" class="knowledge" aria-label="维修资料检索结果">
          <header class="knowledge__head">
            <h3>维修资料</h3>
            <span class="muted">
              {{ knowledge.search.matched ? `${hits.length} 条命中` : "未命中" }}
              <template v-if="knowledge.scopeApplied"> · 已按机型过滤</template>
            </span>
          </header>
          <p v-if="!knowledge.search.matched || hits.length === 0" class="knowledge__empty">
            没有找到与该部件相关的资料。可以换一个部件、补充故障现象后重试；
            <strong>不会</strong>用通用话术冒充维修依据。
          </p>
          <ol v-else class="knowledge__list">
            <li v-for="hit in hits" :key="hit.chunkId">
              <div class="knowledge__title">
                <RouterLink :to="`/knowledge/${hit.documentId}`">{{ hit.title }}</RouterLink>
                <span class="badge" :class="{ 'badge--generic': hit.scopeMatch === 'GENERIC' }">
                  {{ hit.scopeMatch === "MODEL" ? "本机型" : "通用" }}
                </span>
              </div>
              <p class="knowledge__where">
                <span v-if="hit.sectionPath">{{ hit.sectionPath }}</span>
                <span v-if="hit.pageNo"> · 第 {{ hit.pageNo }} 页</span>
                <span v-if="hit.heading"> · {{ hit.heading }}</span>
              </p>
              <p class="knowledge__content">{{ hit.content.slice(0, 180) }}{{ hit.content.length > 180 ? "…" : "" }}</p>
            </li>
          </ol>
          <p class="knowledge__disclaimer">{{ knowledge.search.disclaimer }}</p>
        </section>

        <div v-if="knowledgeError" class="device-panel__error">
          <ErrorState :message="knowledgeError" @retry="searchKnowledge" />
        </div>
        <p v-else-if="knowledgeLoading" class="muted" role="status">正在检索维修资料…</p>
      </aside>
    </div>

    <p class="device-panel__note">
      结构图为通用族示意图，不代表具体型号的精确拆机顺序；拆装前请核对实际螺丝与排线位置。
      部件选择只作为诊断上下文，不参与保修、报价、库存与质检判定。
    </p>
  </section>
</template>

<style scoped>
.device-panel {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.device-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}
.device-panel__head h2 {
  font-size: var(--text-base);
  font-weight: var(--weight-semibold);
}
.device-panel__head p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.device-panel__badge {
  padding: 2px var(--space-2);
  border-radius: var(--radius-sm);
  background: var(--color-surface-muted, #f3f4f6);
  color: var(--color-text-tertiary);
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: 11px;
}
.device-panel__grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(300px, 1fr);
  gap: var(--space-4);
  align-items: start;
}
.device-panel__diagram {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  padding: var(--space-3);
  box-shadow: var(--shadow-xs);
}
.device-panel__side {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  padding: var(--space-4);
  box-shadow: var(--shadow-xs);
  max-height: 760px;
  overflow: auto;
}
.device-panel__hint-title {
  font-size: var(--text-sm);
  font-weight: var(--weight-semibold);
  margin-bottom: var(--space-2);
}
.device-panel__details {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.component {
  border: var(--border-default);
  border-radius: var(--radius-md);
  padding: var(--space-3);
  background: var(--color-surface-muted, #f9fafb);
}
.component header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
}
.component h3 {
  font-size: var(--text-sm);
  font-weight: var(--weight-semibold);
}
.component__remove {
  border: 0;
  background: transparent;
  color: var(--color-text-tertiary);
  font-size: 18px;
  line-height: 1;
  cursor: pointer;
}
.component p {
  margin-top: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  line-height: 1.6;
}
.component__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 3px;
}
.tag,
.cat {
  display: inline-block;
  padding: 1px var(--space-2);
  border-radius: 999px;
  background: var(--color-surface);
  border: var(--border-default);
  color: var(--color-text-tertiary);
  font-size: 10px;
}
.cat {
  margin-right: 3px;
  color: var(--color-warning, #8a5a00);
  border-color: var(--color-warning-border, #f0d9a8);
  background: var(--color-warning-soft, #fff7e6);
}
.device-panel__actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  padding-top: var(--space-2);
  border-top: var(--border-default);
}
.knowledge {
  border-top: var(--border-default);
  padding-top: var(--space-3);
}
.knowledge__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-2);
}
.knowledge__head h3 {
  font-size: var(--text-sm);
  font-weight: var(--weight-semibold);
}
.knowledge__empty {
  margin-top: var(--space-2);
  padding: var(--space-3);
  border: 1px dashed var(--color-border);
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  line-height: 1.6;
}
.knowledge__list {
  margin: var(--space-2) 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.knowledge__list li {
  border: var(--border-default);
  border-radius: var(--radius-sm);
  padding: var(--space-2) var(--space-3);
}
.knowledge__title {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  font-size: var(--text-sm);
  font-weight: var(--weight-medium);
}
.knowledge__title a {
  color: var(--color-link, #1d4ed8);
  text-decoration: none;
}
.knowledge__where {
  margin-top: 2px;
  color: var(--color-text-tertiary);
  font-size: 10px;
}
.knowledge__content {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  line-height: 1.6;
}
.knowledge__disclaimer {
  margin-top: var(--space-2);
  color: var(--color-text-tertiary);
  font-size: 10px;
  line-height: 1.5;
}
.badge {
  padding: 0 5px;
  border-radius: 3px;
  background: var(--color-success-soft, #e6f4ea);
  color: var(--color-success, #1a7f37);
  font-size: 9px;
  font-weight: 600;
}
.badge--generic {
  background: var(--color-surface-muted, #f3f4f6);
  color: var(--color-text-tertiary);
}
.device-panel__note {
  color: var(--color-text-tertiary);
  font-size: 10px;
  line-height: 1.6;
}
.device-panel__unsupported {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}
.muted {
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
}
@media (max-width: 1100px) {
  .device-panel__grid {
    grid-template-columns: 1fr;
  }
  .device-panel__side {
    max-height: none;
  }
}
</style>
