<script setup lang="ts">
import { ref, watch } from "vue";
import { assistantApi, type AssistantAnalysis } from "@/api/assistant";
import { ApiError, errorMessage } from "@/api/errors";
import AppIcon from "@/components/ui/AppIcon.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import PromptBar from "@/components/ui/PromptBar.vue";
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

/** `/` 命令只做提示词模板（纯文本插入），后端协议不变。 */
const PROMPT_COMMANDS = [
  { key: "steps", name: "/排查步骤", description: "按顺序列出可执行的检查步骤" },
  { key: "causes", name: "/可能原因", description: "按可能性排序故障原因" },
  { key: "safety", name: "/安全注意", description: "拆装前的断电与防静电要求" }
];

async function analyze(text?: string) {
  if (!props.canAssist || loading.value) {
    return;
  }
  const content = (typeof text === "string" ? text : question.value).trim();
  loading.value = true;
  error.value = null;
  errorKind.value = null;
  try {
    const analysis = await assistantApi.analyze(props.orderId, {
      question: content || undefined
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
function moveTab(event: KeyboardEvent): void {
  if (!(event.currentTarget instanceof HTMLElement)) return;
  const tabs = Array.from(event.currentTarget.querySelectorAll<HTMLButtonElement>('[role="tab"]'));
  const current = tabs.findIndex((tab) => tab === event.target);
  if (current < 0) return;
  const next = { ArrowRight: current + 1, ArrowLeft: current - 1, Home: 0, End: tabs.length - 1 }[event.key];
  if (next === undefined) return;
  event.preventDefault();
  const tab = tabs[(next + tabs.length) % tabs.length];
  tab.click();
  tab.focus();
}
</script>

<template>
  <section class="card assist" aria-label="智能维修助手">
    <div class="assist__head">
      <div>
        <h2 class="card-title">智能维修助手</h2>
      </div>
    </div>

    <div class="assist__tabs" role="tablist" aria-label="助手模式" @keydown="moveTab">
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
        v-if="canRead"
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

    <div v-if="canRead && subTab === 'search'" role="tabpanel" aria-labelledby="assist-tab-search" class="assist__nested">
      <KnowledgeAssistantPanel :order-id="orderId" :can-read="canRead" />
    </div>

    <div v-else-if="subTab === 'chat'" role="tabpanel" aria-labelledby="assist-tab-chat" class="assist__body">
      <AssistantConversationTab :order-id="orderId" :can-assist="canAssist" :seed="seed" />
    </div>

    <div v-else-if="subTab === 'assist'" role="tabpanel" aria-labelledby="assist-tab-analyze" class="assist__body">
      <div class="assist__ask">
        <PromptBar
          v-model="question"
          placeholder="要分析的问题（留空则按工单故障背景分析）"
          :commands="PROMPT_COMMANDS"
          :busy="loading"
          :stoppable="false"
          allow-empty
          :width="'100%'"
          :radius="14"
          :max-rows="5"
          input-id="assist-question"
          aria-label="要分析的问题"
          @send="analyze"
        />
      </div>

      <p v-if="loading" class="assist__status assist__status--busy" role="status">
        <AppIcon name="clock" :size="13" />正在分析故障…
      </p>
      <ErrorState v-else-if="error" :message="error" @retry="analyze" />

      <EmptyState
        v-else-if="history.length === 0"
        icon="wrench"
        title="暂无分析结果"
        description="发送后将结合本单故障和维修资料生成建议。"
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
.assist__status { display: flex; align-items: center; gap: 6px; padding: var(--space-3); border-radius: var(--radius-sm); font-size: var(--text-sm); }
.assist__status--busy { border-left: 3px solid var(--color-primary-soft-border); background: var(--color-primary-soft); color: var(--color-primary); }
.assist__nested { display: flex; flex-direction: column; gap: var(--space-4); }
/* 内嵌的检索面板去掉自身卡片边框（避免卡中卡的重复边框） */
.assist__nested :deep(.card.kb) { border: none; padding: 0; }
</style>
