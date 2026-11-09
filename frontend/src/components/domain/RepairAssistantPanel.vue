<script setup lang="ts">
import { ref, watch } from "vue";
import { assistantApi, type AssistantAnalysis } from "@/api/assistant";
import { ApiError, errorMessage } from "@/api/errors";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import AssistantAnswerCard from "@/components/domain/AssistantAnswerCard.vue";
import AssistantConversationTab from "@/components/domain/AssistantConversationTab.vue";
import KnowledgeAssistantPanel from "@/components/domain/KnowledgeAssistantPanel.vue";

/**
 * 智能维修助手（P5 一轮 / `ADR-0073`；二轮增加「对话」子页，`ADR-0075`）。
 *
 * <p>三个子页：
 * <ol>
 *   <li><b>智能分析</b>：一次性生成（不持久化、不可采纳，用于快速看结论）；</li>
 *   <li><b>对话</b>：持久化多轮、可恢复、可采纳为诊断草稿、支持流式与取消；</li>
 *   <li><b>资料检索</b>：P4 原有能力，原样保留。</li>
 * </ol>
 *
 * <p>状态诚实：六种可分辨状态 + 模型不可用/超时（503）——绝不把失败渲染成"没有相关资料"。
 */
const props = defineProps<{
  orderId: number;
  /** kb:read（资料检索子页）。 */
  canRead: boolean;
  /** assistant:use（智能分析 / 对话子页）。 */
  canAssist: boolean;
  /**
   * 外部带入的问题（`P6` 设备结构图 → 智能助手）。
   *
   * <p>带入后切到"对话"子页（只有对话页的答案可采纳为草稿），但**不自动发送**：
   * 是否发问、怎么补充现象，由技师决定。
   */
  seed?: { text: string; nonce: number } | null;
}>();

type SubTab = "assist" | "chat" | "search";
/**
 * 初始子页：带 seed 进来时**直接落在"对话"**（只有对话页的答案能采纳为草稿）。
 *
 * <p>这里同时用 `immediate` 的 watch 兜住"挂载后 seed 又变"的情况（技师连点不同部件）。
 */
const subTab = ref<SubTab>(props.canAssist ? (props.seed?.text ? "chat" : "assist") : "search");
watch(
  () => props.seed,
  (value) => {
    if (value?.text && props.canAssist) {
      subTab.value = "chat";
    }
  },
  { immediate: true }
);

const question = ref("");
const loading = ref(false);
const error = ref<string | null>(null);
/** 模型不可用 / 超时的专用错误形态（503 + 4701/4702）。 */
const errorKind = ref<"unavailable" | "timeout" | null>(null);
/** 本会话的一次性分析历史（最新在上；不持久化）。 */
const history = ref<AssistantAnalysis[]>([]);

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
</script>

<template>
  <section class="card assist" aria-label="智能维修助手">
    <div class="assist__head">
      <div>
        <h2 class="card-title">智能维修助手</h2>
        <p class="assist__sub">
          结合当前工单的设备与故障背景、检索知识库生成结构化维修分析；建议仅供参考，需技师审阅确认。
          需要持续追问或采纳建议时，请使用「对话」子页（会保存并与工单绑定）。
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
        v-if="canAssist"
        id="assist-tab-chat"
        type="button"
        role="tab"
        class="assist__tab"
        :class="{ 'assist__tab--active': subTab === 'chat' }"
        :aria-selected="subTab === 'chat'"
        :tabindex="subTab === 'chat' ? 0 : -1"
        @click="subTab = 'chat'"
      >
        <AppIcon name="chart" :size="13" />对话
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

    <div v-else-if="subTab === 'chat'" role="tabpanel" aria-labelledby="assist-tab-chat" class="assist__body">
      <AssistantConversationTab :order-id="orderId" :can-assist="canAssist" :seed="seed" />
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
          一次性分析不保存历史，也不能采纳为草稿。
        </p>
      </div>

      <p v-if="loading" class="assist__status assist__status--busy" role="status">
        <AppIcon name="clock" :size="13" />正在生成……系统正在检索知识并组织分析，请勿重复提交。
      </p>
      <ErrorState v-else-if="error" :message="error" @retry="analyze" />

      <EmptyState
        v-else-if="history.length === 0"
        icon="wrench"
        title="还没有生成过分析"
        description="点击「生成分析」，系统会自动带入当前工单的设备型号与故障现象，并结合知识库给出结构化的可能原因、检查步骤与维修建议。"
      />

      <template v-else>
        <AssistantAnswerCard
          v-for="analysis in history"
          :key="analysis.generation.requestId"
          :analysis="analysis"
        />
      </template>
    </div>
  </section>
</template>

<style scoped>
.assist { padding: var(--space-5) var(--space-6); display: flex; flex-direction: column; gap: var(--space-4); }
.assist__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-4); }
.assist__sub { margin-top: var(--space-1); color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.6; max-width: 72ch; }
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
.assist__hint { color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; }
.assist__status { display: flex; align-items: center; gap: 6px; padding: var(--space-3); border-radius: var(--radius-sm); font-size: var(--text-sm); }
.assist__status--busy { border-left: 3px solid var(--color-primary-soft-border); background: var(--color-primary-soft); color: var(--color-primary); }
.assist__nested { display: flex; flex-direction: column; gap: var(--space-4); }
/* 内嵌的检索面板去掉自身卡片边框（避免卡中卡的重复边框） */
.assist__nested :deep(.card.kb) { border: none; padding: 0; }

@media (max-width: 720px) {
  .assist__ask-row { flex-direction: column; }
  .assist__ask-actions { flex-direction: row; }
}
</style>
