import { ApiError, ForbiddenError, NetworkError, UnauthorizedError, type ApiErrorData } from "./errors";
import { clearTokens, getTokens, setTokens } from "./session";

/** 与后端 `{code,msg,data}` 信封一致。 */
interface Envelope<T> {
  code: number;
  msg: string;
  data: T;
}

export type QueryValue = string | number | boolean | null | undefined | Array<string | number>;
export type Query = Record<string, QueryValue>;

export interface RequestOptions {
  method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  body?: unknown;
  query?: Query;
  idempotencyKey?: string;
  /** 已经是二进制/HTML 的响应（报告正文），不走 JSON 信封。 */
  rawText?: boolean;
  /** 登录/刷新等公开端点不附带令牌，也不触发续期。 */
  anonymous?: boolean;
}

const API_BASE = "/api";

/** 单飞续期锁：并发 401 只发一次 refresh，其余请求等待同一个 Promise（AGENTS §8.4）。 */
let refreshPromise: Promise<boolean> | null = null;

function buildUrl(path: string, query?: Query): string {
  const url = new URL(API_BASE + path, window.location.origin);
  if (!query) {
    return url.pathname + url.search;
  }
  for (const [key, value] of Object.entries(query)) {
    if (value === undefined || value === null || value === "") {
      continue;
    }
    if (Array.isArray(value)) {
      for (const item of value) {
        url.searchParams.append(key, String(item));
      }
    } else {
      url.searchParams.append(key, String(value));
    }
  }
  return url.pathname + url.search;
}

async function refreshTokens(): Promise<boolean> {
  const tokens = getTokens();
  if (!tokens) {
    return false;
  }
  try {
    const response = await fetch(API_BASE + "/auth/refresh", {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "application/json" },
      body: JSON.stringify({ refreshToken: tokens.refreshToken })
    });
    if (!response.ok) {
      clearTokens();
      return false;
    }
    const envelope = (await response.json()) as Envelope<{ accessToken: string; refreshToken: string }>;
    if (envelope.code !== 0 || !envelope.data) {
      clearTokens();
      return false;
    }
    setTokens({ accessToken: envelope.data.accessToken, refreshToken: envelope.data.refreshToken });
    return true;
  } catch {
    return false;
  }
}

function ensureRefresh(): Promise<boolean> {
  if (!refreshPromise) {
    refreshPromise = refreshTokens().finally(() => {
      refreshPromise = null;
    });
  }
  return refreshPromise;
}

/**
 * 供非 `request` 通道（SSE 流式、二进制下载）复用的单飞续期入口。
 *
 * <p>这些通道自己发 fetch，无法享受 `send()` 的 401 自动续期；导出本函数让它们
 * 在 401 时显式续期一次，避免"流式请求恰好过期就一直失败"。
 */
export function ensureFreshSession(): Promise<boolean> {
  return ensureRefresh();
}

function notifySessionExpired(): void {
  if (typeof window !== "undefined") {
    window.dispatchEvent(new CustomEvent("wxxm:session-expired"));
  }
}

/** 授权代次失效（后端 `X-Auth-Reason`）：**不续期**，直接要求重新登录。 */
function notifyAuthVersionChanged(): void {
  if (typeof window !== "undefined") {
    window.dispatchEvent(new CustomEvent("wxxm:auth-version-changed"));
  }
}

/**
 * 后端在 401 上给出的原因（`RestAuthenticationEntryPoint`）。
 *
 * <p>`AUTH_VERSION_CHANGED` = 令牌本身没过期，但角色授权/角色/网点/口令变了。
 * 此时**不能续期**：续期会拿到新权限并静默继续，用户会以为"还是原来的权限"。
 * 正确做法是清会话、回登录页，用新权限重新进入。
 */
const AUTH_REASON_HEADER = "X-Auth-Reason";
const AUTH_REASON_VERSION_CHANGED = "AUTH_VERSION_CHANGED";

async function send(path: string, options: RequestOptions, retrying: boolean): Promise<Response> {
  const headers = new Headers({ Accept: "application/json" });
  const tokens = getTokens();
  if (!options.anonymous && tokens) {
    headers.set("Authorization", `Bearer ${tokens.accessToken}`);
  }
  const isFormData = options.body instanceof FormData;
  if (options.body !== undefined && !isFormData) {
    headers.set("Content-Type", "application/json");
  }
  if (options.idempotencyKey) {
    headers.set("Idempotency-Key", options.idempotencyKey);
  }

  let response: Response;
  try {
    response = await fetch(buildUrl(path, options.query), {
      method: options.method ?? "GET",
      headers,
      // FormData 必须原样交给浏览器：手工设 Content-Type 会丢掉 multipart 的 boundary
      body: options.body === undefined ? undefined : isFormData ? (options.body as FormData) : JSON.stringify(options.body)
    });
  } catch {
    throw new NetworkError();
  }

  if (response.status === 401 && !options.anonymous && !retrying) {
    // 授权代次失效：跳过续期（见 notifyAuthVersionChanged 的说明）
    if (response.headers.get(AUTH_REASON_HEADER) === AUTH_REASON_VERSION_CHANGED) {
      clearTokens();
      notifyAuthVersionChanged();
      throw new UnauthorizedError("权限已变更，请重新登录");
    }
    const refreshed = await ensureRefresh();
    if (refreshed) {
      return send(path, options, true);
    }
    clearTokens();
    notifySessionExpired();
    throw new UnauthorizedError();
  }
  return response;
}

/**
 * 发起一次 API 请求。
 *
 * 错误分支：
 * - HTTP 403 → `ForbiddenError`（页面必须显示"无权限"，不是"加载失败"）；
 * - HTTP 401 且续期失败 → `UnauthorizedError` + `wxxm:session-expired` 事件；
 * - 网络失败 → `NetworkError`；
 * - 其余 `code != 0` / 4xx / 5xx → `ApiError`（带 code/data/reason）。
 */
export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const response = await send(path, options, false);

  if (options.rawText) {
    const text = await response.text();
    if (!response.ok) {
      throw new ApiError(response.status, response.status, text || "请求失败", null);
    }
    return text as T;
  }

  let envelope: Envelope<T> | null = null;
  const text = await response.text().catch(() => { throw new NetworkError(); });
  if (text) {
    try {
      envelope = JSON.parse(text) as Envelope<T>;
    } catch {
      throw new ApiError(500, response.status, "响应不是合法 JSON", null);
    }
  }

  if (response.status === 403) {
    throw new ForbiddenError(envelope?.msg ?? "无权限访问该资源", (envelope?.data as Record<string, unknown>) ?? null);
  }
  if (response.status === 401) {
    clearTokens();
    if (response.headers.get(AUTH_REASON_HEADER) === AUTH_REASON_VERSION_CHANGED) {
      notifyAuthVersionChanged();
      throw new UnauthorizedError(envelope?.msg ?? "权限已变更，请重新登录");
    }
    notifySessionExpired();
    throw new UnauthorizedError(envelope?.msg ?? undefined);
  }
  if (!response.ok || !envelope || envelope.code !== 0) {
    throw new ApiError(
      envelope?.code ?? response.status,
      response.status,
      envelope?.msg ?? `请求失败（HTTP ${response.status}）`,
      (envelope?.data as Record<string, unknown>) ?? null
    );
  }
  return envelope.data;
}

/** 公开端点（登录），不附带令牌、不触发续期。 */
export function postPublic<T>(path: string, body: unknown): Promise<T> {
  return request<T>(path, { method: "POST", body, anonymous: true });
}

/**
 * 取二进制响应（附件下载）。
 *
 * <p>**为什么不直接用 `<a href>`**：本项目令牌在 `sessionStorage`（`ADR-0048`），
 * 不在 Cookie 里，`<a>` 不会带 `Authorization`，只能靠"URL 里塞令牌"绕过——
 * 那会把令牌写进历史记录与 Referer，**明确禁止**。因此先带令牌取回 Blob，再交给
 * `<a download>` / `URL.createObjectURL` 触发保存。
 *
 * @param path    相对路径（`/attachments/1?inline=true`）
 * @param options 附加选项（`rawUrl` 表示 path 已含查询串）
 * @returns 二进制内容与解析出的文件名
 */
export async function requestBlob(path: string, options: RequestOptions = {}): Promise<{ blob: Blob; fileName: string }> {
  const response = await send(path, { ...options, rawText: true }, false);
  if (!response.ok) {
    let message = `下载失败（HTTP ${response.status}）`;
    try {
      const envelope = (await response.json()) as Envelope<unknown>;
      if (envelope?.msg) {
        message = envelope.msg;
      }
    } catch {
      // 非 JSON 错误体：保留状态码文案
    }
    if (response.status === 403) {
      throw new ForbiddenError(message, null);
    }
    if (response.status === 401) {
      clearTokens();
      notifySessionExpired();
      throw new UnauthorizedError(message);
    }
    throw new ApiError(response.status, response.status, message, null);
  }
  const disposition = response.headers.get("Content-Disposition") ?? "";
  const match = /filename\*=UTF-8''([^;]+)/i.exec(disposition);
  const fileName = match ? decodeURIComponent(match[1]) : "attachment";
  return { blob: await response.blob(), fileName };
}

/**
 * multipart 上传（`POST` + `FormData`）。
 *
 * <p>**不设 `Content-Type`**：浏览器要自己带 boundary，手写会把请求写坏。
 * 与 {@link request} 共用同一套错误映射（401/403/业务码），避免上传路径另起一套。
 */
export async function postForm<T>(path: string, form: FormData): Promise<T> {
  const tokens = getTokens();
  let response: Response;
  try {
    response = await fetch(API_BASE + path, {
      method: "POST",
      body: form,
      headers: tokens ? { Authorization: `Bearer ${tokens.accessToken}` } : {}
    });
  } catch {
    throw new NetworkError();
  }
  const text = await response.text();
  let envelope: Envelope<T> | null = null;
  try {
    envelope = text ? (JSON.parse(text) as Envelope<T>) : null;
  } catch {
    envelope = null;
  }
  if (response.status === 401) {
    throw new UnauthorizedError();
  }
  if (response.status === 403) {
    throw new ForbiddenError("无权限执行该操作");
  }
  if (!response.ok || !envelope || envelope.code !== 0) {
    throw new ApiError(
      envelope?.code ?? response.status,
      response.status,
      envelope?.msg ?? `请求失败（HTTP ${response.status}）`,
      (envelope?.data as ApiErrorData) ?? null
    );
  }
  return envelope.data;
}
