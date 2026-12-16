<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useAssistSeed } from "@/composables/useAssistSeed";
import {
  assistantApi,
  streamAssistantMessage,
  type AssistantAdoption,
  type AssistantAnalysis,
  type AssistantConversation,
  type AssistantMessage,
  type AssistantModelOption,
  type AssistantRoutingMode
} from "@/api/assistant";
import { ApiError, errorMessage } from "@/api/errors";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import AnimatedList, { type AnimatedListItem } from "@/components/ui/AnimatedList.vue";
import PromptBar from "@/components/ui/PromptBar.vue";
import AssistantAnswerCard from "@/components/domain/AssistantAnswerCard.vue";
import ModelSwitch from "@/components/domain/ModelSwitch.vue";

/**
 * 多轮对话（P5 二轮 / `ADR-0075`）。
 *
 * <p>与「智能分析」的区别：对话**持久化**（刷新/换人可恢复），因此可以：
 * 继续追问、回看历史、把建议采纳为诊断草稿（有 messageId 才能追溯）。
 *
 * <p>状态诚实：
 * <ul>
 *   <li>流式 `delta` 只是"生成中的预览"，不可复制、不带引用；</li>
 *   <li>`generation.completed` 才是正式回答（引用卡来自后端绑定）；</li>
 *   <li>失败/取消时**保留用户问题**，不伪造回答；</li>
 *   <li>旧请求（已取消/已切换对话）返回不覆盖当前界面。</li>
 * </ol>
 */
const props = defineProps<{
  orderId: number;
  canAssist: boolean;
  /** 外部带入的问题（设备结构图/诊断草稿入口），只预填输入框，不自动发送。 */
  seed?: { text: string; nonce: number } | null;
}>();

const conversations = ref<AssistantConversation[]>([]);
const active = ref<AssistantConversation | null>(null);
const messages = ref<AssistantMessage[]>([]);
const total = ref(0);
const page = ref(1);
const loadingList = ref(false);
const loadingDetail = ref(false);
const sending = ref(false);
const error = ref<string | null>(null);
const errorKind = ref<"unavailable" | "timeout" | "rate" | "budget" | "forbidden" | null>(null);
const question = ref("");

// 外部带入的问题（设备结构图 → 智能助手）：只填进输入框，由技师决定是否发送。
// 不自动发送是有意的——自动发送会让"助手建议"看起来像是系统主动下的结论。
// `immediate` 是必需的：本组件通常是在"设置 seed + 切 tab"的同一 tick 里被新建的。
useAssistSeed(() => props.seed, question);
const generatedChars = ref(0);
const phase = ref<string | null>(null);
const streamRequestId = ref(0);
const abortController = ref<AbortController | null>(null);
const cancelled = ref(false);

const adoptions = ref<Record<string, AssistantAdoption>>({});
const pendingAdopt = ref<{
  messageId: number;
  kind: "INSPECTION_STEP" | "REPAIR_SUGGESTION";
  index: number;
  text: string;
  refs: string[];
  chunkIds: number[];
  title: string;
} | null>(null);
const adoptBusy = ref(false);
const adoptError = ref<string | null>(null);

const modes = ref<AssistantRoutingMode[]>(["LOCAL_ONLY"]);
const selectedMode = ref<AssistantRoutingMode>("LOCAL_ONLY");
/** 模型来源探测结果（由 ModelSwitch 上报，避免同一份状态请求两次）。 */
const modelOptions = ref<AssistantModelOption[]>([]);

const canSend = computed(() => props.canAssist && !sending.value && active.value?.status === "OPEN");

function modeOf(option: AssistantModelOption): AssistantRoutingMode {
  return option.cloud ? "CLOUD_ONLY" : "LOCAL_ONLY";
}

/** 输入条里的模型选择：只列服务端真实探测到的来源，不可用的置灰并显示原因。 */
const promptModels = computed(() =>
  modelOptions.value.map((option) => ({
    key: modeOf(option),
    name: option.cloud ? "DeepSeek API" : "本地模型",
    tag: option.statusLabel,
    disabled: !option.selectable
  }))
);

/** `/` 命令只做提示词模板（纯文本插入），不改后端协议。 */
const PROMPT_COMMANDS = [
  { key: "steps", name: "/排查步骤", description: "按顺序列出可执行的检查步骤" },
  { key: "causes", name: "/可能原因", description: "按可能性排序故障原因" },
  { key: "verify", name: "/验证方法", description: "修完后如何确认已排除" }
];

const conversationItems = computed<AnimatedListItem[]>(() =>
  conversations.value.map((conversation) => ({
    id: conversation.id,
    title: conversation.title || `对话 #${conversation.id}`,
    description: `${conversation.statusLabel} · ${conversation.messageCount} 条${
      conversation.ownerName ? ` · ${conversation.mine ? "我" : conversation.ownerName}` : ""
    }`
  }))
);

const activeConversationIndex = computed(() =>
  conversations.value.findIndex((conversation) => conversation.id === active.value?.id)
);

function onConversationSelect(_item: AnimatedListItem, index: number): void {
  openConversationAt(index);
}

/**
 * 键盘上下移动即加载：这个列表的"选中"有副作用（拉消息），
 * 所以不能像命令面板那样只改高亮不动数据——否则会出现"看起来选中了但内容没变"。
 */
function onConversationFocus(index: number): void {
  openConversationAt(index);
}

function openConversationAt(index: number): void {
  const conversation = conversations.value[index];
  if (sending.value || !conversation || conversation.id === active.value?.id) {
    return;
  }
  void selectConversation(conversation);
}

function onModelPick(key: string): void {
  if (key === "LOCAL_ONLY" || key === "CLOUD_ONLY" || key === "AUTO") {
    selectedMode.value = key;
  }
}

function adoptionKey(messageId: number, kind: string, index: number): string {
  return `${messageId}:${kind}:${index}`;
}

function adoptionsFor(messageId: number): Record<string, AssistantAdoption> {
  const out: Record<string, AssistantAdoption> = {};
  for (const [key, value] of Object.entries(adoptions.value)) {
    if (key.startsWith(`${messageId}:`)) {
      out[key.slice(String(messageId).length + 1)] = value;
    }
  }
  return out;
}

function mergeAdoptions(rows: AssistantAdoption[]) {
  const next = { ...adoptions.value };
  for (const row of rows) {
    next[adoptionKey(row.messageId, row.kind, row.index)] = row;
  }
  adoptions.value = next;
}

async function loadOptions() {
  try {
    const options = await assistantApi.options();
    modes.value = options.allowedModes.length ? options.allowedModes : ["LOCAL_ONLY"];
    // 新会话默认模式：优先云端（已配置时），否则本地。服务端与页面同源，不各自猜。
    const preferred = options.newConversationMode ?? options.defaultMode;
    selectedMode.value = modes.value.includes(preferred) ? preferred : modes.value[0];
  } catch {
    // 选项失败不阻断对话（后端仍会用部署默认值）
  }
}

async function loadConversations(autoSelect = true) {
  loadingList.value = true;
  try {
    const result = await assistantApi.listConversations(props.orderId, 1, 50);
    conversations.value = result.records;
    if (autoSelect && !active.value && result.records.length > 0) {
      await selectConversation(result.records[0]);
    }
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loadingList.value = false;
  }
}

async function selectConversation(conversation: AssistantConversation) {
  if (sending.value) return;
  active.value = conversation;
  messages.value = [];
  total.value = 0;
  page.value = 1;
  error.value = null;
  errorKind.value = null;
  generatedChars.value = 0;
  await loadMessages();
  await loadAdoptions();
}

let revision = 0;
async function loadMessages() {
  if (!active.value) {
    return;
  }
  const requestId = ++revision;
  const conversationId = active.value.id;
  loadingDetail.value = true;
  try {
    const detail = await assistantApi.getConversation(active.value.id, page.value, 50);
    if (requestId !== revision || active.value?.id !== conversationId) return;
    if (page.value === 1) {
      messages.value = detail.messages;
    } else {
      messages.value = [...detail.messages, ...messages.value];
    }
    total.value = detail.total;
    active.value = detail.conversation;
  } catch (ex) {
    if (requestId !== revision) return;
    if (ex instanceof ApiError && ex.httpStatus === 403) {
      errorKind.value = "forbidden";
      error.value = "该对话已无法访问";
    } else {
      error.value = errorMessage(ex);
    }
  } finally {
    if (requestId === revision) loadingDetail.value = false;
  }
}

async function loadMore() {
  if (!active.value || messages.value.length >= total.value) {
    return;
  }
  page.value += 1;
  await loadMessages();
}

async function loadAdoptions() {
  try {
    const result = await assistantApi.listAdoptions(props.orderId, 1, 100);
    mergeAdoptions(result.records);
  } catch {
    // 采纳状态展示失败不影响对话本身
  }
}

async function createConversation() {
  if (sending.value || !props.canAssist) {
    return;
  }
  error.value = null;
  try {
    const created = await assistantApi.createConversation(props.orderId);
    conversations.value = [created, ...conversations.value];
    await selectConversation(created);
  } catch (ex) {
    error.value = errorMessage(ex);
  }
}

async function closeConversation() {
  if (sending.value || !active.value) {
    return;
  }
  try {
    const closed = await assistantApi.closeConversation(active.value.id);
    if (active.value?.id === closed.id) active.value = closed;
    conversations.value = conversations.value.map((item) => (item.id === closed.id ? closed : item));
  } catch (ex) {
    error.value = errorMessage(ex);
  }
}

function classifyError(ex: unknown) {
  if (ex instanceof ApiError) {
    if (ex.httpStatus === 429 || ex.code === 4705) {
      errorKind.value = "rate";
      error.value = "请求过于频繁，请稍等片刻再发送。";
    } else if (ex.code === 4704) {
      errorKind.value = "budget";
      error.value = "云端预算已用尽，当前模式无法生成；可切换到本地模型继续。";
    } else if (ex.code === 4703) {
      errorKind.value = "unavailable";
      error.value = "云端模型当前不可用（未配置或未启用），请改用本地模型。";
    } else if (ex.httpStatus === 503) {
      errorKind.value = ex.code === 4702 ? "timeout" : "unavailable";
      error.value = ex.code === 4702 ? "生成超时，请稍后重试。" : "生成服务当前不可用，请稍后重试。";
    } else if (ex.httpStatus === 403) {
      errorKind.value = "forbidden";
      error.value = "无权在该工单上使用助手。";
    } else {
      error.value = errorMessage(ex);
    }
  } else {
    error.value = errorMessage(ex);
  }
}

/**
 * 主动切换到本地模型（云端不可用时的明确出口）。
 *
 * <p>切换只改下一次请求的 Provider，**不清空对话历史**——上下文继续可用，
 * 只是由另一个模型接着答。这是"不静默替换"的另一半：替换必须由用户按下按钮。
 */
function switchToLocal() {
  selectedMode.value = "LOCAL_ONLY";
  error.value = null;
  errorKind.value = null;
}

async function send(textOverride?: string) {
  if (!canSend.value || !active.value) {
    return;
  }
  const text = (textOverride ?? question.value).trim();
  sending.value = true;
  error.value = null;
  errorKind.value = null;
  generatedChars.value = 0;
  phase.value = "正在准备…";
  cancelled.value = false;
  const requestId = ++streamRequestId.value;
  const controller = new AbortController();
  abortController.value = controller;
  const conversationId = active.value.id;
  let acceptedUserMessageId: number | null = null;

  try {
    await streamAssistantMessage(
      conversationId,
      { question: text || undefined, mode: selectedMode.value },
      {
        onAccepted: (payload) => {
          if (requestId !== streamRequestId.value) {
            return;
          }
          acceptedUserMessageId = payload.userMessageId;
          const now = new Date().toISOString();
          messages.value = [
            ...messages.value,
            {
              id: payload.userMessageId,
              conversationId,
              sequence: (messages.value[messages.value.length - 1]?.sequence ?? 0) + 1,
              role: "USER",
              content: text || "（按工单背景分析）",
              answerType: null,
              provider: null,
              model: null,
              requestId: null,
              citationCount: 0,
              createdAt: now,
              analysis: null
            }
          ];
          total.value += 1;
          question.value = "";
        },
        onStarted: () => {
          if (requestId === streamRequestId.value) {
            phase.value = "正在检索知识并生成…";
          }
        },
        onProgress: (payload) => {
          if (requestId === streamRequestId.value) {
            phase.value = payload.message ?? "正在校验回答与引用…";
          }
        },
        onDelta: (payload) => {
          if (requestId === streamRequestId.value) {
            generatedChars.value = payload.receivedChars;
          }
        },
        onCompleted: (payload) => {
          if (requestId !== streamRequestId.value) {
            return;
          }
          generatedChars.value = 0;
          phase.value = null;
          messages.value = [...messages.value, payload.assistantMessage];
          total.value += 1;
          active.value = payload.conversation;
          conversations.value = conversations.value.map((item) =>
            item.id === payload.conversation.id ? payload.conversation : item
          );
        },
        onFailed: (payload) => {
          if (requestId !== streamRequestId.value) {
            return;
          }
          generatedChars.value = 0;
          phase.value = null;
          error.value = payload.message || "生成失败，请稍后重试。";
        }
      },
      controller.signal
    );
  } catch (ex) {
    if (controller.signal.aborted) {
      cancelled.value = true;
      phase.value = null;
      generatedChars.value = 0;
      if (acceptedUserMessageId === null) {
        // 问题还没落库就被取消：保持输入框内容，避免用户重打
        question.value = text;
      }
    } else {
      classifyError(ex);
      phase.value = null;
    }
  } finally {
    if (requestId === streamRequestId.value) {
      sending.value = false;
      abortController.value = null;
    }
  }
}

function cancel() {
  abortController.value?.abort();
  abortController.value = null;
  sending.value = false;
  phase.value = null;
  generatedChars.value = 0;
  cancelled.value = true;
}

function requestAdopt(message: AssistantMessage, kind: "INSPECTION_STEP" | "REPAIR_SUGGESTION", index: number) {
  const analysis: AssistantAnalysis | null = message.analysis;
  if (!analysis) {
    return;
  }
  const items = kind === "INSPECTION_STEP" ? analysis.inspectionSteps : analysis.repairSuggestions;
  const item = items[index];
  if (!item) {
    return;
  }
  const chunkIds = analysis.citations
    .filter((citation) => item.refs.includes(citation.label))
    .map((citation) => citation.chunkId);
  pendingAdopt.value = {
    messageId: message.id,
    kind,
    index,
    text: item.text,
    refs: item.refs,
    chunkIds,
    title: analysis.citations.find((citation) => item.refs.includes(citation.label))?.title ?? ""
  };
  adoptError.value = null;
}

async function confirmAdopt() {
  const pending = pendingAdopt.value;
  if (!pending || adoptBusy.value) {
    return;
  }
  adoptBusy.value = true;
  adoptError.value = null;
  try {
    const adoption = await assistantApi.adopt(pending.messageId, pending.kind, pending.index);
    mergeAdoptions([adoption]);
    pendingAdopt.value = null;
  } catch (ex) {
    adoptError.value = errorMessage(ex);
  } finally {
    adoptBusy.value = false;
  }
}

watch(
  () => props.orderId,
  async () => {
    active.value = null;
    conversations.value = [];
    messages.value = [];
    await loadConversations();
  }
);

onMounted(async () => {
  await loadOptions();
  await loadConversations();
  // 带预填问题进来、但还没有可用的对话：**新建一个空对话**给预填一个落点。
  // 不这样做的话，"对话"子页只显示空态（还没有对话），输入框根本不存在，
  // 预填问题就无处安放——这正是 P1-6 的最后一环。
  // 只建对话、不发消息：是否发问由技师决定（自动发送会让助手建议像是系统下的结论）。
  if (props.seed?.text && props.canAssist && !active.value) {
    await createConversation();
  }
});
onBeforeUnmount(() => {
  revision++;
  cancel();
});
</script>

<template>
  <div class="chat">
    <div v-if="!canAssist" class="chat__notice" role="status">
      <AppIcon name="shield" :size="13" />当前账号没有助手使用权限，无法发起对话。
    </div>

    <div class="chat__layout">
      <aside class="chat__side" aria-label="对话列表">
        <div class="chat__side-head">
          <span>对话</span>
          <button type="button" class="chat__new" :disabled="!canAssist || sending" @click="createConversation">
            <AppIcon name="plus" :size="12" />新建
          </button>
        </div>
        <p v-if="loadingList" class="chat__hint">加载中…</p>
        <p v-else-if="conversations.length === 0" class="chat__hint">还没有对话，点「新建」开始。</p>
        <AnimatedList
          v-else
          :items="conversationItems"
          :selected-index="activeConversationIndex"
          :select-on-hover="false"
          :width="'100%'"
          :max-height="340"
          :radius="8"
          :gap="3"
          :show-gradients="conversations.length > 6"
          aria-label="对话列表"
          @update:selected-index="onConversationFocus"
          @select="onConversationSelect"
        />
      </aside>

      <section class="chat__main" aria-label="对话内容">
        <!-- 模型来源切换：始终可见，不藏在设置里（ROUND-2 / 3.1） -->
        <div class="chat__switch">
          <ModelSwitch v-model="selectedMode" :disabled="sending" @loaded="modelOptions = $event" />
        </div>

        <EmptyState
          v-if="!active"
          icon="wrench"
          title="开始一次可追溯的维修对话"
          description="对话会保存在当前工单下：刷新后可恢复，同网点的维修人员也能回看。AI 建议可采纳为诊断草稿，但不会自动改变工单状态、质保或报价。"
        />

        <template v-else>
          <header class="chat__head">
            <div>
              <h3 class="chat__title">{{ active.title || `对话 #${active.id}` }}</h3>
              <p class="chat__sub">
                {{ active.statusLabel }} · {{ active.messageCount }} 条消息
                <template v-if="active.ownerName"> · 创建人 {{ active.ownerName }}</template>
                · 对话内容与引用会留档，不含客户个人信息
              </p>
            </div>
            <AppButton
              v-if="active.status === 'OPEN'"
              variant="ghost"
              size="sm"
              icon="x"
              :disabled="sending" @click="closeConversation"
            >
关闭对话
</AppButton>
          </header>

          <div v-if="messages.length < total" class="chat__more">
            <button type="button" class="chat__more-btn" :disabled="loadingDetail || sending" @click="loadMore">加载更早的消息（{{ total - messages.length }} 条）</button>
          </div>

          <div v-if="loadingDetail && messages.length === 0" class="chat__hint">加载对话…</div>

          <div v-else class="chat__messages">
            <template v-for="message in messages" :key="message.id">
              <div v-if="message.role === 'USER'" class="chat__user">
                <span class="chat__user-label">技师</span>
                <p class="chat__user-text">{{ message.content }}</p>
              </div>
              <AssistantAnswerCard
                v-else-if="message.analysis"
                :analysis="message.analysis"
                :message-id="message.id"
                :adoptions="adoptionsFor(message.id)"
                :can-adopt="canAssist"
                @adopt="(payload) => requestAdopt(message, payload.kind, payload.index)"
              />
              <div v-else class="chat__broken">
                该条回答的结构化内容不可用（历史数据损坏），仅保留摘要：{{ message.content }}
              </div>
            </template>

            <div v-if="sending" class="chat__stream" role="status" aria-live="polite">
              <p class="chat__phase">
                <AppIcon name="clock" :size="12" />{{ phase ?? "正在分析维修资料…" }}
                <span v-if="generatedChars > 0" class="chat__chars">已生成 {{ generatedChars }} 字</span>
              </p>
              <p class="chat__preview-hint">模型正在生成，内容尚未校验；完成并通过结构校验后才会显示正式建议与来源。</p>
              <button type="button" class="chat__cancel" @click="cancel">取消生成</button>
            </div>
          </div>

          <p v-if="cancelled && !sending" class="chat__cancelled" role="status">
            已取消生成。你的问题已保存，可稍后重试。
          </p>
          <ErrorState v-if="error" :message="error" @retry="send" />
          <p v-if="errorKind === 'budget' || errorKind === 'unavailable'" class="chat__hint">
            可以改问本地模型继续：
            <button type="button" class="chat__inline-link" @click="switchToLocal">切换到本地模型</button>
          </p>

          <div class="chat__composer">
            <PromptBar
              v-model="question"
              :placeholder="active.status === 'CLOSED' ? '对话已关闭' : '继续追问：现象、机型、已经做过的检查…'"
              :commands="PROMPT_COMMANDS"
              :models="promptModels"
              :default-model="selectedMode"
              :busy="sending"
              :disabled="!canSend"
              :width="'100%'"
              :radius="14"
              :max-rows="5"
              input-id="chat-question"
              aria-label="继续追问"
              hint="Enter 发送 · Shift+Enter 换行 · 助手建议需技师确认，不会自动改工单状态、质保或报价"
              @send="(text) => send(text)"
              @stop="cancel"
              @update:model="onModelPick"
            />
            <p v-if="active.status === 'CLOSED'" class="chat__hint">对话已关闭，不能继续追问。</p>
          </div>
        </template>
      </section>
    </div>

    <div v-if="pendingAdopt" class="adopt-confirm" role="dialog" aria-label="确认采纳为诊断草稿">
      <h4>采纳为诊断草稿？</h4>
      <p class="adopt-confirm__text">{{ pendingAdopt.text }}</p>
      <p class="adopt-confirm__meta">
        来源：{{ pendingAdopt.title || "知识库" }} · 引用 {{ pendingAdopt.refs.join("、") }} ·
        真实知识块 {{ pendingAdopt.chunkIds.join("、") || "—" }}
      </p>
      <p class="adopt-confirm__warn">
        采纳只生成**可编辑草稿**，不会改变工单状态、质保结论、报价或库存；正式诊断请走原有提交流程。
      </p>
      <p v-if="adoptError" class="adopt-confirm__error">{{ adoptError }}</p>
      <div class="adopt-confirm__actions">
        <AppButton variant="ghost" size="sm" @click="pendingAdopt = null">取消</AppButton>
        <AppButton size="sm" :loading="adoptBusy" @click="confirmAdopt">确认采纳</AppButton>
      </div>
    </div>
  </div>
</template>

<style scoped>
.chat { display: flex; flex-direction: column; gap: var(--space-3); }
.chat__notice { display: flex; align-items: center; gap: 6px; padding: var(--space-3); border-radius: var(--radius-sm); background: var(--color-surface-sunken); color: var(--color-text-tertiary); font-size: var(--text-xs); }
.chat__layout { display: grid; grid-template-columns: 220px minmax(0, 1fr); gap: var(--space-4); align-items: start; }
.chat__side { border: var(--border-default); border-radius: var(--radius-sm); padding: var(--space-3); display: flex; flex-direction: column; gap: var(--space-2); background: var(--color-surface); }
.chat__side-head { display: flex; align-items: center; justify-content: space-between; color: var(--color-text-secondary); font-size: var(--text-xs); font-weight: var(--weight-medium); }
.chat__new { display: inline-flex; align-items: center; gap: 3px; border: none; background: transparent; color: var(--color-primary); font-size: var(--text-xs); cursor: pointer; }
.chat__main { display: flex; flex-direction: column; gap: var(--space-3); min-width: 0; }
.chat__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-3); }
.chat__title { font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-text); }
.chat__sub { color: var(--color-text-tertiary); font-size: 10px; margin-top: 2px; }
.chat__hint { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.chat__switch { padding: var(--space-3) var(--space-4); border: var(--border-default); border-radius: var(--radius-sm); background: var(--color-surface); }
.chat__inline-link { border: none; background: none; padding: 0; color: var(--color-primary); font-size: var(--text-xs); cursor: pointer; text-decoration: underline; }
.chat__more { text-align: center; }
.chat__more-btn { border: none; background: transparent; color: var(--color-primary); font-size: var(--text-xs); cursor: pointer; }
.chat__messages { display: flex; flex-direction: column; gap: var(--space-3); }
.chat__user { align-self: flex-end; max-width: 80%; border: var(--border-default); border-radius: var(--radius-sm); padding: var(--space-2) var(--space-3); background: var(--color-primary-soft); }
.chat__user-label { color: var(--color-primary); font-size: 10px; }
.chat__user-text { color: var(--color-text); font-size: var(--text-sm); line-height: 1.6; white-space: pre-wrap; }
.chat__broken { border: 1px dashed var(--color-warning-border); border-radius: var(--radius-sm); padding: var(--space-3); color: var(--color-warning); font-size: var(--text-xs); }
.chat__stream { border: 1px dashed var(--color-primary-soft-border); border-radius: var(--radius-sm); padding: var(--space-3); background: var(--color-surface-sunken); display: flex; flex-direction: column; gap: var(--space-2); }
.chat__phase { display: flex; align-items: center; gap: 4px; color: var(--color-primary); font-size: var(--text-xs); }
.chat__chars { margin-left: 8px; color: var(--color-text-tertiary); font-variant-numeric: tabular-nums; }
.chat__preview-hint { color: var(--color-text-tertiary); font-size: 10px; }
.chat__cancel { align-self: flex-start; border: none; background: transparent; color: var(--color-danger); font-size: var(--text-xs); cursor: pointer; }
.chat__cancelled { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.chat__composer { border-top: var(--border-default); padding-top: var(--space-3); display: flex; flex-direction: column; gap: var(--space-2); }
.adopt-confirm { position: fixed; right: var(--space-5); bottom: var(--space-5); z-index: var(--z-modal, 40); width: min(420px, calc(100vw - 32px)); border: var(--border-default); border-radius: var(--radius-sm); padding: var(--space-4); background: var(--color-surface); box-shadow: var(--shadow-lg, 0 12px 32px rgba(0, 0, 0, 0.16)); display: flex; flex-direction: column; gap: var(--space-2); }
.adopt-confirm h4 { font-size: var(--text-sm); color: var(--color-text); }
.adopt-confirm__text { color: var(--color-text-secondary); font-size: var(--text-sm); line-height: 1.6; }
.adopt-confirm__meta { color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; }
.adopt-confirm__warn { color: var(--color-warning); font-size: 10px; line-height: 1.6; }
.adopt-confirm__error { color: var(--color-danger); font-size: var(--text-xs); }
.adopt-confirm__actions { display: flex; justify-content: flex-end; gap: var(--space-2); }
@media (max-width: 860px) {
  .chat__layout { grid-template-columns: 1fr; }
  .chat__side { order: 2; }
}
</style>
