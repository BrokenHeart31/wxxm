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
  trustLevel: string;
  instructionRisk: boolean;
}

/** 检索响应（`disclaimer` 由后端下发）。 */
export interface KnowledgeSearchResult {
  query: string;
  matched: boolean;
  disclaimer: string;
  semantic: boolean;
  embeddingModel: string;
  candidates: number;
  hits: KnowledgeHit[];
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
  }
};
