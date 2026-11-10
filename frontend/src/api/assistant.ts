import { ensureFreshSession, request } from "./client";
import { ApiError, NetworkError } from "./errors";
import { getTokens } from "./session";

/**
 * 智能维修助手 API（`ADR-0073` / `ADR-0074` / `ADR-0075`，契约 v2.9）。
 *
 * 权限：`assistant:use` + 工单权限（后端 OrderAccessGuard / 对话归属校验）。
 * 模型不可用 / 超时是 HTTP 503（4701/4702）；云端不可用 4703；预算 4704；限流 429/4705。
 */

/** 回答类型闭集（后端确定性判定，不信模型自评）。 */
export type AssistantAnswerType =
  | "ANSWERED"
  | "PARTIALLY_ANSWERED"
  | "INSUFFICIENT_EVIDENCE"
  | "NO_RELEVANT_KNOWLEDGE"
  | "GENERATION_FAILED";

/** 路由模式（部署只开放其中一部分）。 */
export type AssistantRoutingMode = "LOCAL_ONLY" | "CLOUD_ONLY" | "AUTO";

/** 单条建议。`unverified=true` = 该条没有有效来源支撑（引用被剔除或缺失）。 */
export interface AssistantItem {
  text: string;
  refs: string[];
  unverified: boolean;
}

/** 引用卡：由后端从检索真实命中构造，模型无权提供这些字段。 */
export interface AssistantCitation {
  label: string;
  chunkId: number;
  documentId: number;
  title: string;
  docVersion: string;
  docTypeLabel: string;
  sectionPath: string | null;
  pageNo: number | null;
  content: string;
  similarity: number;
  scopeMatch: "MODEL" | "GENERIC" | "NONE" | "UNSCOPED";
  source: string | null;
}

/** 生成追踪（与 model_call_log 同口径；不含 prompt 与个人信息）。 */
export interface AssistantGenerationInfo {
  requestId: string;
  provider: string;
  model: string;
  modelRevision: string | null;
  modelCalled: boolean;
  elapsedMs: number;
  promptTokens: number | null;
  completionTokens: number | null;
  contextChunks: number;
  contextChars: number;
  candidates: number;
  citationCount: number;
  rejectedCitationCount: number;
  answerType: AssistantAnswerType;
  failureCategory: string | null;
  requestedMode: AssistantRoutingMode;
  routingMode: AssistantRoutingMode;
  fallbackUsed: boolean;
  fallbackReason: string | null;
  cloudAuthorized: boolean;
  providerAttempts: number;
  finishReason: string | null;
  estimatedCostMicros: number | null;
  costCurrency: string | null;
  priceVersion: string | null;
  usageEstimated: boolean;
  streamed: boolean;
}

/** 分析响应。`needsTechnicianReview` 后端恒 true。 */
export interface AssistantAnalysis {
  orderId: number;
  question: string;
  answerType: AssistantAnswerType;
  answerTypeLabel: string;
  summary: string | null;
  possibleCauses: AssistantItem[];
  inspectionSteps: AssistantItem[];
  repairSuggestions: AssistantItem[];
  warnings: AssistantItem[];
  missingInformation: string[];
  notes: string;
  confidence: "low" | "medium" | "high" | null;
  needsTechnicianReview: boolean;
  disclaimer: string;
  genericOnly: boolean;
  context: {
    brand: string | null;
    deviceModel: string | null;
    deviceLabel: string | null;
    faultType: string | null;
    faultDescription: string | null;
    diagnosis: string | null;
  };
  citations: AssistantCitation[];
  generation: AssistantGenerationInfo;
  failureCategory: string | null;
  errorBrief: string | null;
}

/** 对话（依附工单）。 */
export interface AssistantConversation {
  id: number;
  orderId: number;
  ownerStaffId: number;
  ownerName: string | null;
  branchId: number;
  title: string | null;
  status: "OPEN" | "CLOSED";
  statusLabel: string;
  messageCount: number;
  lastMessageAt: string | null;
  createdAt: string | null;
  mine: boolean;
}

/** 对话消息。`analysis` 仅助手消息有（含真实 chunkId 引用卡）。 */
export interface AssistantMessage {
  id: number;
  conversationId: number;
  sequence: number;
  role: "USER" | "ASSISTANT";
  content: string;
  answerType: AssistantAnswerType | null;
  provider: string | null;
  model: string | null;
  requestId: string | null;
  citationCount: number;
  createdAt: string | null;
  analysis: AssistantAnalysis | null;
}

export interface AssistantConversationDetail {
  conversation: AssistantConversation;
  messages: AssistantMessage[];
  total: number;
  current: number;
  size: number;
}

export interface AssistantAskResult {
  conversation: AssistantConversation;
  userMessage: AssistantMessage;
  assistantMessage: AssistantMessage | null;
  analysis: AssistantAnalysis;
}

export interface AssistantPage<T> {
  records: T[];
  total: number;
  current: number;
  size: number;
}

/** 采纳草稿（不是正式诊断）。 */
export interface AssistantAdoption {
  id: number;
  orderId: number;
  conversationId: number;
  messageId: number;
  kind: "INSPECTION_STEP" | "REPAIR_SUGGESTION";
  index: number;
  suggestionText: string;
  draftText: string;
  refs: string[];
  chunkIds: number[];
  provider: string | null;
  model: string | null;
  requestId: string | null;
  status: "DRAFT" | "APPLIED";
  statusLabel: string;
  adoptedBy: number;
  adoptedAt: string | null;
  appliedRevisionId: number | null;
  appliedAt: string | null;
}

/** 管理员统计（无 prompt / 客户信息 / 凭据）。 */
export interface AssistantStats {
  from: string;
  to: string;
  totalCalls: number;
  modelCalls: number;
  cloudCalls: number;
  successCalls: number;
  successRate: number;
  avgElapsedMs: number;
  p95ElapsedMs: number;
  promptTokens: number;
  completionTokens: number;
  estimatedCostMicros: number;
  currency: string | null;
  localFailures: number;
  fallbackCalls: number;
  streamedCalls: number;
  byDay: Array<{
    date: string;
    calls: number;
    cloudCalls: number;
    failedCalls: number;
    avgElapsedMs: number;
    estimatedCostMicros: number;
  }>;
  byModel: Array<{
    provider: string;
    model: string;
    calls: number;
    failedCalls: number;
    avgElapsedMs: number;
    promptTokens: number;
    completionTokens: number;
    estimatedCostMicros: number;
  }>;
  budget: {
    allowed: boolean;
    reason: string;
    description: string;
    dailyUsed: number;
    dailyLimit: number;
    monthlyUsed: number;
    monthlyLimit: number;
  };
  config: {
    mode: AssistantRoutingMode;
    allowedModes: AssistantRoutingMode[];
    allowCloudFallback: boolean;
    cloudEnabled: boolean;
    cloudConfigured: boolean;
    cloudProviderId: string | null;
    cloudModel: string | null;
    priceVersion: string | null;
    priceCurrency: string | null;
    localStreaming: boolean;
    cloudStreaming: boolean;
  };
}

export interface AssistantAskInput {
  question?: string;
  docTypes?: number[];
  topK?: number;
  mode?: AssistantRoutingMode;
}

/** 模型来源状态（服务端探测结论，前端不自行推断）。 */
export type AssistantModelStatus = "ONLINE" | "OFFLINE" | "UNCONFIGURED" | "DISABLED";

/**
 * 一个可切换的模型来源（`ROUND-2` / 三）。
 *
 * <p>刻意不含 baseUrl / keyHint：技师只需要知道"选哪个、能不能用"。
 */
export interface AssistantModelOption {
  code: string;
  label: string;
  kind: "LOCAL" | "CLOUD";
  model: string | null;
  models: string[];
  selectable: boolean;
  status: AssistantModelStatus;
  statusLabel: string;
  detail: string | null;
  cloud: boolean;
}

/** 助手窗口顶部的模型切换视图。 */
export interface AssistantModelSwitch {
  options: AssistantModelOption[];
  defaultCode: string;
}

export const assistantApi = {
  /** 一次性分析（不进入对话，不可采纳）。 */
  analyze(orderId: number, input: AssistantAskInput = {}) {
    return request<AssistantAnalysis>(`/assistant/orders/${orderId}/analyze`, {
      method: "POST",
      body: input
    });
  },

  /** 当前部署开放的路由模式。 */
  options() {
    return request<{
      allowedModes: AssistantRoutingMode[];
      defaultMode: AssistantRoutingMode;
      newConversationMode?: AssistantRoutingMode;
      cloudFallbackEnabled: boolean;
    }>("/assistant/options");
  },

  /**
   * 可切换的模型来源（本地 / 云端）。
   *
   * <p>服务端判定每个来源的在线状态与可选性；前端只负责渲染，不猜。
   */
  models() {
    return request<AssistantModelSwitch>("/assistant/models");
  },

  createConversation(orderId: number, title?: string) {
    return request<AssistantConversation>(`/assistant/orders/${orderId}/conversations`, {
      method: "POST",
      body: { title }
    });
  },

  listConversations(orderId: number, current = 1, size = 20) {
    return request<AssistantPage<AssistantConversation>>(`/assistant/orders/${orderId}/conversations`, {
      query: { current, size }
    });
  },

  getConversation(conversationId: number, current = 1, size = 50) {
    return request<AssistantConversationDetail>(`/assistant/conversations/${conversationId}`, {
      query: { current, size }
    });
  },

  /** 同步追问（慢；界面优先用流式）。 */
  ask(conversationId: number, input: AssistantAskInput) {
    return request<AssistantAskResult>(`/assistant/conversations/${conversationId}/messages`, {
      method: "POST",
      body: input
    });
  },

  closeConversation(conversationId: number) {
    return request<AssistantConversation>(`/assistant/conversations/${conversationId}/close`, {
      method: "POST"
    });
  },

  /** 采纳一条建议为诊断草稿（幂等）。 */
  adopt(messageId: number, kind: "INSPECTION_STEP" | "REPAIR_SUGGESTION", index: number) {
    return request<AssistantAdoption>(`/assistant/messages/${messageId}/adoptions`, {
      method: "POST",
      body: { kind, index }
    });
  },

  listAdoptions(orderId: number, current = 1, size = 50) {
    return request<AssistantPage<AssistantAdoption>>(`/assistant/orders/${orderId}/adoptions`, {
      query: { current, size }
    });
  },

  updateAdoptionDraft(adoptionId: number, draftText: string) {
    return request<AssistantAdoption>(`/assistant/adoptions/${adoptionId}`, {
      method: "PATCH",
      body: { draftText }
    });
  },

  /** 管理员统计（需要 assistant:admin）。 */
  stats(from?: string, to?: string) {
    return request<AssistantStats>("/assistant/admin/stats", { query: { from, to } });
  }
};

/** 流式回调（事件名与后端闭集一致）。 */
export interface AssistantStreamHandlers {
  onAccepted?: (payload: { streamId: string; conversationId: number; userMessageId: number }) => void;
  onStarted?: (payload: { streamId: string; orderId: number; mode: string }) => void;
  onProgress?: (payload: { stage: string; message?: string }) => void;
  onDelta?: (payload: { receivedChars: number; preview: boolean }) => void;
  onCompleted?: (payload: {
    conversation: AssistantConversation;
    userMessage: AssistantMessage;
    assistantMessage: AssistantMessage;
    analysis: AssistantAnalysis;
  }) => void;
  onFailed?: (payload: { answerType: string; failureCategory: string | null; errorBrief: string | null; message: string }) => void;
}

/**
 * 流式追问（SSE over fetch）。
 *
 * <p>为什么不用 EventSource：EventSource 不能带 Authorization 头，也不能发 POST。
 * 这里用 fetch + ReadableStream 手工解析 SSE；返回 AbortSignal 供"取消生成"使用。
 *
 * <p>**`generation.delta` 只是预览**：正式回答只认 `generation.completed.analysis`。
 */
export function streamAssistantMessage(
  conversationId: number,
  input: AssistantAskInput,
  handlers: AssistantStreamHandlers,
  signal: AbortSignal
): Promise<void> {
  return streamOnce(conversationId, input, handlers, signal, true);
}

async function streamOnce(
  conversationId: number,
  input: AssistantAskInput,
  handlers: AssistantStreamHandlers,
  signal: AbortSignal,
  allowRefresh: boolean
): Promise<void> {
  {
    const tokens = getTokens();
    const response = await fetch(`/api/assistant/conversations/${conversationId}/messages/stream`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Accept: "text/event-stream",
        ...(tokens ? { Authorization: `Bearer ${tokens.accessToken}` } : {})
      },
      body: JSON.stringify(input),
      signal
    });
    if (response.status === 401 && allowRefresh) {
      const refreshed = await ensureFreshSession();
      if (refreshed) {
        return streamOnce(conversationId, input, handlers, signal, false);
      }
    }
    if (!response.ok) {
      const text = await response.text();
      let code = response.status;
      let msg = `请求失败（HTTP ${response.status}）`;
      try {
        const envelope = JSON.parse(text) as { code?: number; msg?: string };
        code = envelope.code ?? code;
        msg = envelope.msg ?? msg;
      } catch {
        // 非 JSON 错误体：保留状态码文案
      }
      throw new ApiError(code, response.status, msg);
    }
    if (!response.body) {
      throw new NetworkError("浏览器不支持流式响应");
    }
    const reader = response.body.getReader();
    const decoder = new TextDecoder("utf-8");
    let buffer = "";
    for (;;) {
      const { value, done } = await reader.read();
      if (done) {
        break;
      }
      buffer += decoder.decode(value, { stream: true });
      const frames = buffer.split("\n\n");
      buffer = frames.pop() ?? "";
      for (const frame of frames) {
        dispatchFrame(frame, handlers);
      }
    }
    if (buffer.trim()) {
      dispatchFrame(buffer, handlers);
    }
  }
}

function dispatchFrame(frame: string, handlers: AssistantStreamHandlers): void {
  let event = "message";
  const dataLines: string[] = [];
  for (const line of frame.split("\n")) {
    if (line.startsWith("event:")) {
      event = line.slice(6).trim();
    } else if (line.startsWith("data:")) {
      dataLines.push(line.slice(5).trim());
    }
  }
  if (dataLines.length === 0) {
    return;
  }
  let data: unknown = null;
  try {
    data = JSON.parse(dataLines.join("\n"));
  } catch {
    return;
  }
  switch (event) {
    case "request.accepted":
      handlers.onAccepted?.(data as { streamId: string; conversationId: number; userMessageId: number });
      break;
    case "generation.started":
      handlers.onStarted?.(data as { streamId: string; orderId: number; mode: string });
      break;
    case "generation.progress":
      handlers.onProgress?.(data as { stage: string; message?: string });
      break;
    case "generation.delta":
      handlers.onDelta?.(data as { receivedChars: number; preview: boolean });
      break;
    case "generation.completed":
      handlers.onCompleted?.(data as Parameters<NonNullable<AssistantStreamHandlers["onCompleted"]>>[0]);
      break;
    case "generation.failed":
      handlers.onFailed?.(data as { answerType: string; failureCategory: string | null; errorBrief: string | null; message: string });
      break;
    default:
      break;
  }
}
