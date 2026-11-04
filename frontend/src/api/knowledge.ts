import { postForm, request, type Query } from "./client";

/** 知识文档（与后端 `KnowledgeDocumentVO` 同形）。 */
export interface KnowledgeDocument {
  documentId: number;
  title: string;
  docType: number;
  docTypeLabel: string;
  brand: string | null;
  deviceModel: string | null;
  docVersion: string;
  source: string;
  fileName: string;
  mimeType: string;
  sizeBytes: number;
  fileHash: string;
  status: number;
  statusLabel: string;
  parseError: string | null;
  chunkCount: number;
  embeddingModel: string | null;
  embeddingDim: number | null;
  parsedAt: string | null;
  indexedAt: string | null;
  enabled: boolean;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
  /** 索引是否属于当前 embedding 模型（false = 重建前检索不到）。 */
  needsReindex: boolean | null;
}

/** 知识片段。 */
export interface KnowledgeChunk {
  chunkId: number;
  chunkNo: number;
  blockType: number;
  heading: string | null;
  sectionPath: string | null;
  content: string;
  pageNo: number | null;
  tokenEstimate: number;
  charStart: number;
  charEnd: number;
  embedded: boolean;
}

/** 检索命中（带来源与信任级别）。 */
export interface KnowledgeHit {
  chunkId: number;
  documentId: number;
  title: string;
  docType: number;
  docTypeLabel: string;
  docVersion: string;
  brand: string | null;
  deviceModel: string | null;
  source: string | null;
  heading: string | null;
  sectionPath: string | null;
  pageNo: number | null;
  content: string;
  score: number;
  similarity: number;
  lexicalScore: number;
  /** MODEL = 本机型资料；GENERIC = 通用资料（该机型没有专属手册时也会返回它，但必须标出来）。 */
  scopeMatch: "MODEL" | "GENERIC";
  trustLevel: string;
  instructionRisk: boolean;
}

/** 索引状态摘要（检索响应里携带）。 */
export interface KnowledgeIndexBrief {
  modelId: string;
  dimension: number;
  semantic: boolean;
  indexedDocs: number;
  staleDocs: number;
  warning: string | null;
}

/** 检索响应（`disclaimer` 由后端下发）。 */
export interface KnowledgeSearchResult {
  query: string;
  matched: boolean;
  disclaimer: string;
  semantic: boolean;
  embeddingModel: string;
  embeddingRevision: string | null;
  /** 本次实际扫描并打分的可见片段数（不是"截断后的候选数"）。 */
  candidates: number;
  /** true = 触发安全阀，结果可能不完整（正常规模恒为 false）。 */
  truncated: boolean;
  /** MODEL/GENERIC/NONE/UNSCOPED：整体型号范围判定。 */
  scopeMatch: "MODEL" | "GENERIC" | "NONE" | "UNSCOPED";
  index: KnowledgeIndexBrief;
  hits: KnowledgeHit[];
}

/** 重建任务。 */
export interface KnowledgeIndexRun {
  runId: number;
  modelId: string;
  modelRevision: string | null;
  dimension: number;
  scope: string;
  scopeValue: string | null;
  totalDocs: number;
  succeededDocs: number;
  failedDocs: number;
  skippedDocs: number;
  /** 剩余篇数（管理端进度用）。 */
  remainingDocs: number;
  chunksIndexed: number;
  status: number;
  statusLabel: string;
  error: string | null;
  lastDocumentId: number | null;
  leaseOwner: string | null;
  heartbeatAt: string | null;
  startedAt: string;
  finishedAt: string | null;
  createdBy: string;
}

/** 索引状态（`GET /knowledge/index-status`）。 */
export interface KnowledgeIndexStatus {
  modelId: string;
  modelRevision: string | null;
  dimension: number;
  semantic: boolean;
  totalDocs: number;
  indexedDocs: number;
  staleDocs: number;
  failedDocs: number;
  pendingDocs: number;
  searchableChunks: number;
  consistent: boolean;
  warning: string | null;
  /** 服务端当前生效的检索参数（评测报告与排障用）。 */
  retrieval: {
    minSimilarity: number;
    minCoverage: number;
    rrfK: number;
    topK: number;
    batchSize: number;
    maxScanChunks: number;
  };
  lastRun: KnowledgeIndexRun | null;
}

/** 工单上下文知识助手响应。 */
export interface KnowledgeOrderSuggestion {
  orderId: number;
  context: {
    brand: string | null;
    deviceModel: string | null;
    deviceLabel: string | null;
    faultType: string | null;
    faultDescription: string | null;
    diagnosis: string | null;
  };
  suggestedQuery: string;
  query: string;
  scopeApplied: boolean;
  search: KnowledgeSearchResult;
}

export interface KnowledgeListQuery extends Query {
  current?: number;
  size?: number;
  keyword?: string;
  status?: number;
  docType?: number;
  brand?: string;
  enabled?: boolean;
}

export interface KnowledgeImportInput {
  file: File;
  title: string;
  docType: number;
  source: string;
  brand?: string;
  deviceModel?: string;
  docVersion?: string;
  desensitized?: boolean;
}

/** 知识库 API（`/api/knowledge/**`）。 */
export const knowledgeApi = {
  list(query: KnowledgeListQuery) {
    return request<{ records: KnowledgeDocument[]; total: number; current: number; size: number; pages: number }>(
      "/knowledge/documents",
      { query }
    );
  },

  detail(id: number, chunks = true) {
    return request<{ document: KnowledgeDocument; chunks: KnowledgeChunk[] }>(
      `/knowledge/documents/${id}`,
      { query: { chunks } }
    );
  },

  importDocument(input: KnowledgeImportInput) {
    const form = new FormData();
    form.append("file", input.file);
    form.append("title", input.title);
    form.append("docType", String(input.docType));
    form.append("source", input.source);
    if (input.brand) form.append("brand", input.brand);
    if (input.deviceModel) form.append("deviceModel", input.deviceModel);
    if (input.docVersion) form.append("docVersion", input.docVersion);
    if (input.desensitized) form.append("desensitized", "true");
    return postForm<KnowledgeDocument>("/knowledge/documents", form);
  },

  reindex(id: number) {
    return request<KnowledgeDocument>(`/knowledge/documents/${id}/reindex`, { method: "POST", body: {} });
  },

  setEnabled(id: number, enabled: boolean) {
    return request<KnowledgeDocument>(`/knowledge/documents/${id}`, {
      method: "PATCH",
      body: { enabled }
    });
  },

  search(input: { query: string; brand?: string; deviceModel?: string; docTypes?: number[]; topK?: number }) {
    return request<KnowledgeSearchResult>("/knowledge/search", { method: "POST", body: input });
  },

  /** 索引状态：当前模型 / 覆盖度 / 需重建篇数。 */
  indexStatus() {
    return request<KnowledgeIndexStatus>("/knowledge/index-status");
  },

  /** 发起批量重建（异步，返回 runId）。 */
  rebuild(input: { scope?: string; scopeValue?: string; maxDocs?: number } = {}) {
    return request<KnowledgeIndexRun>("/knowledge/reindex", { method: "POST", body: input });
  },

  rebuildStatus(runId: number) {
    return request<KnowledgeIndexRun>(`/knowledge/reindex/${runId}`);
  },

  /** 工单上下文检索（服务端读工单、做数据权限校验）。 */
  suggestForOrder(orderId: number, input: { q?: string; docTypes?: number[]; topK?: number; applyScope?: boolean } = {}) {
    return request<KnowledgeOrderSuggestion>(`/knowledge/orders/${orderId}/suggest`, {
      query: {
        q: input.q,
        docTypes: input.docTypes?.length ? input.docTypes.join(",") : undefined,
        topK: input.topK,
        applyScope: input.applyScope
      }
    });
  }
};
