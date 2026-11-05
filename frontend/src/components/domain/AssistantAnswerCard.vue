<script setup lang="ts">
import { computed, ref } from "vue";
import { RouterLink } from "vue-router";
import type { AssistantAdoption, AssistantAnalysis, AssistantItem } from "@/api/assistant";
import AppIcon from "@/components/ui/AppIcon.vue";

/**
 * 单条助手回答卡（一次性分析与多轮对话共用）。
 *
 * <p>三条纪律原样保留（与 P5 一轮一致）：
 * <ol>
 *   <li>引用只认后端引用卡：K 标签点击展开的是后端绑定的真实 chunk；</li>
 *   <li>`unverified` 必须显式提示"无有效来源支撑"，不能静默；</li>
 *   <li>免责声明与"需技师审阅"由后端下发，前端只渲染。</li>
 * </ol>
 *
 * <p>P5 二轮新增：建议可**采纳为诊断草稿**（只有对话消息有 messageId 时可用；
 * 一次性分析不落库，没有可追溯的 messageId，因此不显示采纳按钮）。
 */
const props = defineProps<{
  analysis: AssistantAnalysis;
  /** 助手消息 id（对话消息才有；一次性分析为 null）。 */
  messageId?: number | null;
  /** 已采纳草稿：key = `${kind}:${index}`。 */
  adoptions?: Record<string, AssistantAdoption>;
  /** 是否可采纳（assistant:use + 有 messageId）。 */
  canAdopt?: boolean;
}>();

const emit = defineEmits<{
  (event: "adopt", payload: { kind: "INSPECTION_STEP" | "REPAIR_SUGGESTION"; index: number }): void;
}>();

const ANSWER_TYPE_META: Record<string, { tone: string; icon: string }> = {
  ANSWERED: { tone: "ok", icon: "check" },
  PARTIALLY_ANSWERED: { tone: "warn", icon: "info" },
  INSUFFICIENT_EVIDENCE: { tone: "info", icon: "info" },
  NO_RELEVANT_KNOWLEDGE: { tone: "muted", icon: "search" },
  GENERATION_FAILED: { tone: "error", icon: "alert" }
};

const CONFIDENCE_LABEL: Record<string, string> = { low: "低", medium: "中", high: "高" };
const MODE_LABEL: Record<string, string> = { LOCAL_ONLY: "仅本地", CLOUD_ONLY: "仅云端", AUTO: "自动" };

const expandedCitations = ref<Set<string>>(new Set());

function citationKey(label: string): string {
  return `${props.analysis.generation.requestId}:${label}`;
}

function toggleCitation(label: string) {
  const next = new Set(expandedCitations.value);
  if (next.has(citationKey(label))) {
    next.delete(citationKey(label));
  } else {
    next.add(citationKey(label));
  }
  expandedCitations.value = next;
}

function citationExpanded(label: string): boolean {
  return expandedCitations.value.has(citationKey(label));
}

function citationOf(label: string) {
  return props.analysis.citations.find((c) => c.label === label) ?? null;
}

function similarityPercent(value: number): string {
  return `${Math.round(Math.max(0, Math.min(1, value)) * 100)}%`;
}

function adoptionOf(kind: "INSPECTION_STEP" | "REPAIR_SUGGESTION", index: number): AssistantAdoption | null {
  return props.adoptions?.[`${kind}:${index}`] ?? null;
}

function canAdoptItem(item: AssistantItem): boolean {
  return Boolean(props.canAdopt && props.messageId && !item.unverified && item.refs.length > 0);
}

const elapsed = computed(() => `${(props.analysis.generation.elapsedMs / 1000).toFixed(1)}s`);

const costText = computed(() => {
  const gen = props.analysis.generation;
  if (gen.estimatedCostMicros === null || gen.estimatedCostMicros === undefined) {
    return null;
  }
  const amount = (gen.estimatedCostMicros / 1_000_000).toFixed(4);
  return `${gen.costCurrency ?? ""} ${amount}${gen.usageEstimated ? "（估算）" : ""}`;
});
</script>

<template>
  <article class="answer">
    <header class="answer__head">
      <span class="answer__type" :class="`answer__type--${ANSWER_TYPE_META[analysis.answerType]?.tone ?? 'muted'}`">
        <AppIcon :name="ANSWER_TYPE_META[analysis.answerType]?.icon ?? 'dot'" :size="12" />
        {{ analysis.answerTypeLabel }}
      </span>
      <span class="answer__question" :title="analysis.question">{{ analysis.question }}</span>
      <span class="answer__meta">
        {{ elapsed }} · 引用 {{ analysis.generation.citationCount }} 条<template v-if="analysis.generation.rejectedCitationCount > 0">（剔除 {{ analysis.generation.rejectedCitationCount }} 条无效引用）</template>
      </span>
    </header>

    <p v-if="analysis.genericOnly" class="answer__notice" role="status">
      <AppIcon name="info" :size="13" />该机型没有专属手册，以下分析基于通用资料，请按机型核对后使用。
    </p>

    <template v-if="analysis.summary">
      <p class="answer__summary">{{ analysis.summary }}</p>

      <section v-if="analysis.possibleCauses.length" class="answer__section" aria-label="可能原因">
        <h3>可能原因</h3>
        <ul>
          <li v-for="(item, i) in analysis.possibleCauses" :key="i">
            <span>{{ item.text }}</span>
            <span class="refs">
              <button
                v-for="ref in item.refs"
                :key="ref"
                type="button"
                class="ref"
                :title="citationOf(ref)?.title ?? ''"
                @click="toggleCitation(ref)"
              >{{ ref }}</button>
              <span v-if="item.unverified" class="ref--none">无有效来源支撑</span>
            </span>
          </li>
        </ul>
      </section>

      <section v-if="analysis.inspectionSteps.length" class="answer__section" aria-label="检查步骤">
        <h3>检查步骤</h3>
        <ol>
          <li v-for="(item, i) in analysis.inspectionSteps" :key="i">
            <span>{{ item.text }}</span>
            <span class="refs">
              <button
                v-for="ref in item.refs"
                :key="ref"
                type="button"
                class="ref"
                @click="toggleCitation(ref)"
              >{{ ref }}</button>
              <span v-if="item.unverified" class="ref--none">无有效来源支撑</span>
              <span v-else-if="adoptionOf('INSPECTION_STEP', i)" class="adopt__state">
                已采纳 · {{ adoptionOf("INSPECTION_STEP", i)?.statusLabel }} #{{ adoptionOf("INSPECTION_STEP", i)?.id }}
              </span>
              <button
                v-else-if="canAdoptItem(item)"
                type="button"
                class="adopt"
                :aria-label="`采纳检查步骤 ${i + 1} 为诊断草稿`"
                @click="emit('adopt', { kind: 'INSPECTION_STEP', index: i })"
              >采纳为草稿</button>
            </span>
          </li>
        </ol>
      </section>

      <section v-if="analysis.repairSuggestions.length" class="answer__section" aria-label="维修建议">
        <h3>维修建议</h3>
        <ul>
          <li v-for="(item, i) in analysis.repairSuggestions" :key="i">
            <span>{{ item.text }}</span>
            <span class="refs">
              <button
                v-for="ref in item.refs"
                :key="ref"
                type="button"
                class="ref"
                @click="toggleCitation(ref)"
              >{{ ref }}</button>
              <span v-if="item.unverified" class="ref--none">无有效来源支撑</span>
              <span v-else-if="adoptionOf('REPAIR_SUGGESTION', i)" class="adopt__state">
                已采纳 · {{ adoptionOf("REPAIR_SUGGESTION", i)?.statusLabel }} #{{ adoptionOf("REPAIR_SUGGESTION", i)?.id }}
              </span>
              <button
                v-else-if="canAdoptItem(item)"
                type="button"
                class="adopt"
                :aria-label="`采纳维修建议 ${i + 1} 为诊断草稿`"
                @click="emit('adopt', { kind: 'REPAIR_SUGGESTION', index: i })"
              >采纳为草稿</button>
            </span>
          </li>
        </ul>
      </section>

      <section v-if="analysis.warnings.length" class="answer__section answer__section--warn" aria-label="安全提示">
        <h3><AppIcon name="alert" :size="12" />安全提示</h3>
        <ul>
          <li v-for="(item, i) in analysis.warnings" :key="i">{{ item.text }}</li>
        </ul>
      </section>
    </template>

    <section v-if="analysis.missingInformation.length" class="answer__section answer__section--missing" aria-label="需要补充的信息">
      <h3>{{ analysis.answerType === "NO_RELEVANT_KNOWLEDGE" ? "建议人工检查" : "需要补充的信息" }}</h3>
      <ul>
        <li v-for="(item, i) in analysis.missingInformation" :key="i">{{ item }}</li>
      </ul>
    </section>

    <p v-if="analysis.notes" class="answer__notes">补充说明：{{ analysis.notes }}</p>

    <div v-if="analysis.citations.length" class="answer__citations" aria-label="知识来源">
      <h3>知识来源（{{ analysis.citations.length }} 条，由系统从真实检索结果生成）</h3>
      <div
        v-for="citation in analysis.citations"
        :key="citation.label"
        class="cite"
        :class="{ 'cite--open': citationExpanded(citation.label) }"
      >
        <button
          type="button"
          class="cite__head"
          :aria-expanded="citationExpanded(citation.label)"
          @click="toggleCitation(citation.label)"
        >
          <span class="cite__label">{{ citation.label }}</span>
          <span class="cite__title">{{ citation.title }}</span>
          <span class="cite__meta">
            {{ citation.docVersion }}
            <template v-if="citation.sectionPath"> · {{ citation.sectionPath }}</template>
            <template v-if="citation.pageNo"> · 第{{ citation.pageNo }}页</template>
            · 相关度 {{ similarityPercent(citation.similarity) }}
            · {{ citation.scopeMatch === "MODEL" ? "本机型" : "通用" }}
          </span>
          <AppIcon name="chevronDown" :size="12" />
        </button>
        <div v-if="citationExpanded(citation.label)" class="cite__body">
          <p class="cite__content">{{ citation.content }}</p>
          <RouterLink class="cite__link" :to="`/knowledge/${citation.documentId}`">查看文档与章节</RouterLink>
        </div>
      </div>
    </div>

    <footer class="answer__foot">
      <p class="answer__disclaimer">{{ analysis.disclaimer }}</p>
      <p class="answer__gen">
        模型 {{ analysis.generation.model }}
        <template v-if="analysis.generation.modelRevision">（{{ analysis.generation.modelRevision.slice(0, 19) }}）</template>
        · {{ MODE_LABEL[analysis.generation.routingMode] ?? analysis.generation.routingMode }}
        <template v-if="analysis.generation.fallbackUsed"> · 已降级（{{ analysis.generation.fallbackReason }}）</template>
        · 上下文 {{ analysis.generation.contextChunks }} 片段
        · 置信度 {{ analysis.confidence ? CONFIDENCE_LABEL[analysis.confidence] ?? analysis.confidence : "—" }}
        · 需技师审阅确认
        <template v-if="costText"> · 估算成本 {{ costText }}</template>
        <template v-if="analysis.generation.streamed"> · 流式</template>
        <template v-if="analysis.failureCategory"> · 失败类别 {{ analysis.failureCategory }}</template>
      </p>
    </footer>
  </article>
</template>

<style scoped>
.answer { border: var(--border-default); border-radius: var(--radius-sm); padding: var(--space-4); display: flex; flex-direction: column; gap: var(--space-3); background: var(--color-surface); }
.answer__head { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
.answer__type { display: inline-flex; align-items: center; gap: 4px; padding: 2px var(--space-2); border-radius: var(--radius-xs); font-size: var(--text-xs); font-weight: var(--weight-medium); }
.answer__type--ok { background: var(--color-success-soft); color: var(--color-success); }
.answer__type--warn { background: var(--color-warning-soft); color: var(--color-warning); }
.answer__type--info { background: var(--color-primary-soft); color: var(--color-primary); }
.answer__type--muted { background: var(--color-surface-sunken); color: var(--color-text-tertiary); }
.answer__type--error { background: var(--color-danger-soft); color: var(--color-danger); }
.answer__question { color: var(--color-text-secondary); font-size: var(--text-xs); max-width: 40ch; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.answer__meta { margin-left: auto; color: var(--color-text-tertiary); font-size: 10px; font-variant-numeric: tabular-nums; }
.answer__summary { color: var(--color-text); font-size: var(--text-sm); line-height: 1.7; }
.answer__section h3 { margin-bottom: var(--space-2); color: var(--color-text-secondary); font-size: var(--text-xs); font-weight: var(--weight-medium); display: flex; align-items: center; gap: 4px; }
.answer__section ul, .answer__section ol { margin: 0; padding-left: var(--space-5); display: flex; flex-direction: column; gap: var(--space-2); }
.answer__section li { color: var(--color-text-secondary); font-size: var(--text-sm); line-height: 1.7; display: flex; flex-wrap: wrap; gap: var(--space-2); align-items: baseline; }
.answer__section--warn li { color: var(--color-warning); }
.answer__section--missing { border-top: var(--border-default); padding-top: var(--space-3); }
.answer__notice { display: flex; align-items: center; gap: 6px; padding: var(--space-2) var(--space-3); border-left: 3px solid var(--color-warning-border); background: var(--color-warning-soft); color: var(--color-warning); font-size: var(--text-xs); }
.refs { display: inline-flex; gap: 4px; align-items: center; flex-wrap: wrap; }
.ref { padding: 0 var(--space-2); border: var(--border-default); border-radius: var(--radius-xs); background: var(--color-primary-soft); color: var(--color-primary); font-size: 10px; font-family: var(--font-mono, monospace); cursor: pointer; }
.ref:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 1px; }
.ref--none { color: var(--color-warning); font-size: 10px; }
.adopt { padding: 0 var(--space-2); border: 1px dashed var(--color-primary-soft-border); border-radius: var(--radius-xs); background: transparent; color: var(--color-primary); font-size: 10px; cursor: pointer; }
.adopt:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 1px; }
.adopt__state { color: var(--color-success); font-size: 10px; }
.answer__notes { color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.6; }
.answer__citations h3 { margin-bottom: var(--space-2); color: var(--color-text-secondary); font-size: var(--text-xs); font-weight: var(--weight-medium); }
.cite { border: var(--border-default); border-radius: var(--radius-xs); }
.cite__head { display: flex; align-items: center; gap: var(--space-2); width: 100%; padding: var(--space-2) var(--space-3); background: transparent; border: none; cursor: pointer; font: inherit; text-align: left; }
.cite__head:hover { background: var(--color-surface-sunken); }
.cite__label { padding: 0 var(--space-1); border-radius: var(--radius-xs); background: var(--color-primary-soft); color: var(--color-primary); font-size: 10px; font-family: var(--font-mono, monospace); }
.cite__title { color: var(--color-text); font-size: var(--text-sm); font-weight: var(--weight-medium); }
.cite__meta { color: var(--color-text-tertiary); font-size: 10px; margin-left: auto; }
.cite__body { padding: var(--space-2) var(--space-3) var(--space-3); border-top: var(--border-default); }
.cite__content { color: var(--color-text-secondary); font-size: var(--text-sm); line-height: 1.75; white-space: pre-wrap; }
.cite__link { display: inline-block; margin-top: var(--space-2); color: var(--color-primary); font-size: var(--text-xs); }
.answer__foot { border-top: var(--border-default); padding-top: var(--space-3); display: flex; flex-direction: column; gap: var(--space-1); }
.answer__disclaimer { color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; }
.answer__gen { color: var(--color-text-tertiary); font-size: 10px; font-variant-numeric: tabular-nums; }

@media (max-width: 720px) {
  .answer__meta { margin-left: 0; width: 100%; }
}
</style>
