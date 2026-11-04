<script setup lang="ts">
import { computed, ref } from "vue";
import { RouterLink } from "vue-router";
import { assistantApi, type AssistantAnalysis } from "@/api/assistant";
import { ApiError, errorMessage } from "@/api/errors";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import KnowledgeAssistantPanel from "@/components/domain/KnowledgeAssistantPanel.vue";

/**
 * 智能维修助手（P5 一轮 / `ADR-0073`）。
 *
 * <p>两个子页：「智能分析」（生成）与「资料检索」（P4 原有能力，原样保留）。
 * 设计取舍：
 * <ol>
 *   <li><b>生成不阻塞页面</b>：分析在卡片内异步进行，期间页面其余分区可照常操作；</li>
 *   <li><b>状态诚实</b>：六种可分辨状态（生成中/成功/部分回答/证据不足/无资料/生成失败）
 *       + 模型不可用/超时（503）——绝不把失败渲染成"没有相关资料"；</li>
 *   <li><b>追问保留本地历史</b>：会话内连续提问（后端每次都重新带工单上下文；
 *       对话不做服务端持久化，刷新即清空——P5 一轮的显式边界）；</li>
 *   <li><b>引用只认后端引用卡</b>：建议旁的 K 标签与引用卡一一对应，点开看原文。 </li>
 * </ol>
 */
const props = defineProps<{
  orderId: number;
  /** kb:read（资料检索子页）。 */
  canRead: boolean;
  /** assistant:use（智能分析子页）。 */
  canAssist: boolean;
}>();

type SubTab = "assist" | "search";
const subTab = ref<SubTab>(props.canAssist ? "assist" : "search");

const question = ref("");
const loading = ref(false);
const error = ref<string | null>(null);
/** 模型不可用 / 超时的专用错误形态（503 + 4701/4702）。 */
const errorKind = ref<"unavailable" | "timeout" | null>(null);
/** 本会话的分析历史（最新在上）。 */
const history = ref<AssistantAnalysis[]>([]);

const latest = computed<AssistantAnalysis | null>(() => history.value[0] ?? null);

const ANSWER_TYPE_META: Record<string, { tone: string; icon: string }> = {
  ANSWERED: { tone: "ok", icon: "check" },
  PARTIALLY_ANSWERED: { tone: "warn", icon: "info" },
  INSUFFICIENT_EVIDENCE: { tone: "info", icon: "info" },
  NO_RELEVANT_KNOWLEDGE: { tone: "muted", icon: "search" },
  GENERATION_FAILED: { tone: "error", icon: "alert" }
};

const CONFIDENCE_LABEL: Record<string, string> = { low: "低", medium: "中", high: "高" };

const expandedCitations = ref<Set<string>>(new Set());

function toggleCitation(analysis: AssistantAnalysis, label: string) {
  const key = `${analysis.generation.requestId}:${label}`;
  const next = new Set(expandedCitations.value);
  if (next.has(key)) {
    next.delete(key);
  } else {
    next.add(key);
  }
  expandedCitations.value = next;
}

function citationExpanded(analysis: AssistantAnalysis, label: string): boolean {
  return expandedCitations.value.has(`${analysis.generation.requestId}:${label}`);
}

function citationOf(analysis: AssistantAnalysis, label: string) {
  return analysis.citations.find((c) => c.label === label) ?? null;
}

async function analyze() {
  if (!props.canAssist || loading.value) {
    return;
  }
  loading.value = true;
  error.value = null;
  errorKind.value = null;
  try {
    const analysis = await assistantApi.analyze(props.orderId, {
      question: question.value.trim() || undefined
    });
    history.value.unshift(analysis);
    question.value = "";
  } catch (ex) {
    if (ex instanceof ApiError && ex.httpStatus === 503) {
      errorKind.value = ex.code === 4702 ? "timeout" : "unavailable";
      error.value =
        ex.code === 4702
          ? "生成请求超时（本地模型较慢），请稍后重试。"
          : "智能助手生成服务当前不可用，请稍后重试或联系管理员。";
    } else {
      error.value = errorMessage(ex);
    }
  } finally {
    loading.value = false;
  }
}

function similarityPercent(value: number): string {
  return `${Math.round(Math.max(0, Math.min(1, value)) * 100)}%`;
}

function elapsedSeconds(analysis: AssistantAnalysis): string {
  return `${(analysis.generation.elapsedMs / 1000).toFixed(1)}s`;
}
</script>

<template>
  <section class="card assist" aria-label="智能维修助手">
    <div class="assist__head">
      <div>
        <h2 class="card-title">智能维修助手</h2>
        <p class="assist__sub">
          结合当前工单的设备与故障背景、检索知识库生成结构化维修分析；建议仅供参考，需技师审阅确认。
        </p>
      </div>
    </div>

    <div class="assist__tabs" role="tablist" aria-label="助手模式">
      <button
        v-if="canAssist"
        id="assist-tab-analyze"
        type="button"
        role="tab"
        class="assist__tab"
        :class="{ 'assist__tab--active': subTab === 'assist' }"
        :aria-selected="subTab === 'assist'"
        :tabindex="subTab === 'assist' ? 0 : -1"
        @click="subTab = 'assist'"
      >
        <AppIcon name="wrench" :size="13" />智能分析
      </button>
      <button
        id="assist-tab-search"
        type="button"
        role="tab"
        class="assist__tab"
        :class="{ 'assist__tab--active': subTab === 'search' }"
        :aria-selected="subTab === 'search'"
        :tabindex="subTab === 'search' ? 0 : -1"
        @click="subTab = 'search'"
      >
        <AppIcon name="search" :size="13" />资料检索
      </button>
    </div>

    <div v-if="subTab === 'search'" role="tabpanel" aria-labelledby="assist-tab-search" class="assist__nested">
      <KnowledgeAssistantPanel :order-id="orderId" :can-read="canRead" />
    </div>

    <div v-else-if="subTab === 'assist'" role="tabpanel" aria-labelledby="assist-tab-analyze" class="assist__body">
      <div class="assist__ask">
        <label class="assist__label" for="assist-question">要分析的问题（留空则按工单故障背景分析）</label>
        <div class="assist__ask-row">
          <textarea
            id="assist-question"
            v-model="question"
            class="assist__input"
            rows="2"
            maxlength="500"
            placeholder="例如：屏幕出现彩色竖线该怎么排查？"
            @keydown.ctrl.enter.prevent="analyze"
          />
          <div class="assist__ask-actions">
            <AppButton icon="wrench" :loading="loading" @click="analyze">生成分析</AppButton>
          </div>
        </div>
        <p class="assist__hint">
          本地生成模型速度有限，单次分析可能需要 30~90 秒；生成期间可继续操作页面其他分区。
        </p>
      </div>

      <p v-if="loading" class="assist__status assist__status--busy" role="status">
        <AppIcon name="clock" :size="13" />正在生成……系统正在检索知识并组织分析，请勿重复提交。
      </p>
      <ErrorState v-else-if="error" :message="error" @retry="analyze" />

      <EmptyState
        v-else-if="!latest"
        icon="wrench"
        title="还没有生成过分析"
        description="点击「生成分析」，系统会自动带入当前工单的设备型号与故障现象，并结合知识库给出结构化的可能原因、检查步骤与维修建议。"
      />

      <template v-else>
        <article v-for="analysis in history" :key="analysis.generation.requestId" class="answer">
          <header class="answer__head">
            <span class="answer__type" :class="`answer__type--${ANSWER_TYPE_META[analysis.answerType]?.tone ?? 'muted'}`">
              <AppIcon :name="ANSWER_TYPE_META[analysis.answerType]?.icon ?? 'dot'" :size="12" />
              {{ analysis.answerTypeLabel }}
            </span>
            <span class="answer__question" :title="analysis.question">{{ analysis.question }}</span>
            <span class="answer__meta">
              {{ elapsedSeconds(analysis) }} · 引用 {{ analysis.generation.citationCount }} 条<template v-if="analysis.generation.rejectedCitationCount > 0">（剔除 {{ analysis.generation.rejectedCitationCount }} 条无效引用）</template>
            </span>
          </header>

          <p v-if="analysis.genericOnly" class="assist__notice" role="status">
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
                      :title="citationOf(analysis, ref)?.title ?? ''"
                      @click="toggleCitation(analysis, ref)"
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
                      @click="toggleCitation(analysis, ref)"
                    >{{ ref }}</button>
                    <span v-if="item.unverified" class="ref--none">无有效来源支撑</span>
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
                      @click="toggleCitation(analysis, ref)"
                    >{{ ref }}</button>
                    <span v-if="item.unverified" class="ref--none">无有效来源支撑</span>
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
              :class="{ 'cite--open': citationExpanded(analysis, citation.label) }"
            >
              <button
                type="button"
                class="cite__head"
                :aria-expanded="citationExpanded(analysis, citation.label)"
                @click="toggleCitation(analysis, citation.label)"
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
              <div v-if="citationExpanded(analysis, citation.label)" class="cite__body">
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
              · 上下文 {{ analysis.generation.contextChunks }} 片段
              · 置信度 {{ analysis.confidence ? CONFIDENCE_LABEL[analysis.confidence] ?? analysis.confidence : "—"
              }} · 需技师审阅确认
              <template v-if="analysis.failureCategory"> · 失败类别 {{ analysis.failureCategory }}</template>
            </p>
          </footer>
        </article>
      </template>
    </div>
  </section>
</template>

<style scoped>
.assist { padding: var(--space-5) var(--space-6); display: flex; flex-direction: column; gap: var(--space-4); }
.assist__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-4); }
.assist__sub { margin-top: var(--space-1); color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.6; max-width: 64ch; }
.assist__tabs { display: flex; gap: var(--space-2); border-bottom: var(--border-default); padding-bottom: var(--space-2); }
.assist__tab { display: inline-flex; align-items: center; gap: 6px; padding: var(--space-2) var(--space-3); border: var(--border-default); border-radius: var(--radius-sm) var(--radius-sm) 0 0; background: transparent; color: var(--color-text-tertiary); font-size: var(--text-sm); cursor: pointer; }
.assist__tab--active { background: var(--color-primary-soft); color: var(--color-primary); border-color: var(--color-primary-soft-border); font-weight: var(--weight-medium); }
.assist__tab:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 1px; }
.assist__body { display: flex; flex-direction: column; gap: var(--space-4); }
.assist__ask { display: flex; flex-direction: column; gap: var(--space-2); }
.assist__label { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.assist__ask-row { display: flex; gap: var(--space-3); align-items: stretch; }
.assist__input { flex: 1; min-width: 0; resize: vertical; padding: var(--space-3); border: var(--border-default); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-text); font: inherit; font-size: var(--text-sm); line-height: 1.6; }
.assist__input:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 1px; }
.assist__ask-actions { display: flex; flex-direction: column; gap: var(--space-2); justify-content: center; }
.assist__hint { color: var(--color-text-tertiary); font-size: 10px; }
.assist__status { display: flex; align-items: center; gap: 6px; padding: var(--space-3); border-radius: var(--radius-sm); font-size: var(--text-sm); }
.assist__status--busy { border-left: 3px solid var(--color-primary-soft-border); background: var(--color-primary-soft); color: var(--color-primary); }
.assist__notice { display: flex; align-items: center; gap: 6px; padding: var(--space-2) var(--space-3); border-left: 3px solid var(--color-warning-border); background: var(--color-warning-soft); color: var(--color-warning); font-size: var(--text-xs); }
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
.refs { display: inline-flex; gap: 4px; align-items: center; flex-wrap: wrap; }
.ref { padding: 0 var(--space-2); border: var(--border-default); border-radius: var(--radius-xs); background: var(--color-primary-soft); color: var(--color-primary); font-size: 10px; font-family: var(--font-mono, monospace); cursor: pointer; }
.ref:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 1px; }
.ref--none { color: var(--color-warning); font-size: 10px; }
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
.assist__nested { display: flex; flex-direction: column; gap: var(--space-4); }
/* 内嵌的检索面板去掉自身卡片边框（避免卡中卡的重复边框） */
.assist__nested :deep(.card.kb) { border: none; padding: 0; }

@media (max-width: 720px) {
  .assist__ask-row { flex-direction: column; }
  .assist__ask-actions { flex-direction: row; }
  .answer__meta { margin-left: 0; width: 100%; }
}
</style>
