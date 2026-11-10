import { request } from "./client";

/**
 * AI Provider 管理 API（`ROUND-2` / 三 / 3.2）。
 *
 * <p><b>密钥边界（前端侧）</b>：请求可以带 `apiKey`，响应里**没有**这个字段。
 * 页面只显示 `configured` 与 `keyHint`（掩码）。因此不存在"前端缓存了 Key"这回事，
 * 也不存在"从接口读回来再存 localStorage"的可能——接口压根不返回它。
 */

export type AiProviderStatus = "ONLINE" | "OFFLINE" | "UNCONFIGURED" | "DISABLED";

export interface AiProvider {
  code: string;
  kind: "LOCAL" | "CLOUD";
  displayName: string;
  baseUrl: string;
  model: string;
  models: string[];
  enabled: boolean;
  configured: boolean;
  /** 掩码提示（如 `sk-a…3f9a`）或「由部署环境提供」；未配置为 null。 */
  keyHint: string | null;
  status: AiProviderStatus;
  statusLabel: string;
  statusDetail: string | null;
  latencyMs: number | null;
  version: number;
  restartRequired: boolean;
  structuredOutput: string;
}

export interface AiProviderUpdate {
  baseUrl: string;
  model: string;
  models?: string[];
  structuredOutput?: string;
  /** 不传/空 = 保持原 Key；`__CLEAR__` = 清除。 */
  apiKey?: string;
  enabled: boolean;
  expectedVersion?: number;
}

export interface AiTestResult {
  ok: boolean;
  status: AiProviderStatus;
  message: string;
  models: string[];
  latencyMs: number | null;
}

/** 清除密钥的哨兵值（与服务端常量一致）。 */
export const CLEAR_KEY = "__CLEAR__";

export const aiAdminApi = {
  list() {
    return request<AiProvider[]>("/admin/ai/providers");
  },

  update(code: string, body: AiProviderUpdate) {
    return request<AiProvider>(`/admin/ai/providers/${code}`, { method: "PUT", body });
  },

  test(code: string) {
    return request<AiTestResult>(`/admin/ai/providers/${code}/test`, { method: "POST" });
  },

  refreshModels(code: string) {
    return request<AiProvider>(`/admin/ai/providers/${code}/models/refresh`, { method: "POST" });
  }
};
