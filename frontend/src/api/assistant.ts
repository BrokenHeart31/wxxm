import { request } from "./client";

/**
 * 智能维修助手（`POST /assistant/orders/{id}/analyze`，契约 v2.8 / ADR-0073）。
 *
 * 权限：`assistant:use` + 工单可读（后端 OrderAccessGuard）。
 * 模型不可用 / 超时是 HTTP 503（4701/4702），不伪装成成功回答。
 */

/** 回答类型闭集（后端确定性判定，不信模型自评）。 */
export type AssistantAnswerType =
  | "ANSWERED"
  | "PARTIALLY_ANSWERED"
  | "INSUFFICIENT_EVIDENCE"
  | "NO_RELEVANT_KNOWLEDGE"
  | "GENERATION_FAILED";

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

export const assistantApi = {
  /** 围绕工单生成结构化维修分析（昂贵操作：按钮触发，不自动连发）。 */
  analyze(orderId: number, input: { question?: string; docTypes?: number[]; topK?: number } = {}) {
    return request<AssistantAnalysis>(`/assistant/orders/${orderId}/analyze`, {
      method: "POST",
      body: input
    });
  }
};
