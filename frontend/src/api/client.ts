import { ApiError, ForbiddenError, NetworkError, UnauthorizedError } from "./errors";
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
  method?: "GET" | "POST" | "PATCH" | "DELETE";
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

function notifySessionExpired(): void {
  if (typeof window !== "undefined") {
    window.dispatchEvent(new CustomEvent("wxxm:session-expired"));
  }
}

async function send(path: string, options: RequestOptions, retrying: boolean): Promise<Response> {
  const headers = new Headers({ Accept: "application/json" });
  const tokens = getTokens();
  if (!options.anonymous && tokens) {
    headers.set("Authorization", `Bearer ${tokens.accessToken}`);
  }
  if (options.body !== undefined) {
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
      body: options.body === undefined ? undefined : JSON.stringify(options.body)
    });
  } catch {
    throw new NetworkError();
  }

  if (response.status === 401 && !options.anonymous && !retrying) {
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
  const text = await response.text();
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
