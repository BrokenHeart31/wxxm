/** 前端错误模型：把 HTTP / 业务码 / 网络故障分成可分支的类型（不靠解析文案）。 */

export type ApiErrorData = Record<string, unknown> | null;

/** 后端返回 `code != 0` 或 HTTP 4xx/5xx。 */
export class ApiError extends Error {
  readonly code: number;
  readonly httpStatus: number;
  readonly data: ApiErrorData;
  readonly reason: string | null;

  constructor(code: number, httpStatus: number, message: string, data: ApiErrorData = null) {
    super(message);
    this.name = "ApiError";
    this.code = code;
    this.httpStatus = httpStatus;
    this.data = data;
    const reason = data && typeof data.reason === "string" ? data.reason : null;
    this.reason = reason;
  }

  /** 幂等键被复用到不同请求体（422 + 4202 + IDEMPOTENCY_KEY_REUSED）。 */
  get isIdempotencyKeyReused(): boolean {
    return this.httpStatus === 422 && this.reason === "IDEMPOTENCY_KEY_REUSED";
  }

  /** 业务唯一键冲突（422 + 4202 + BIZ_KEY_CONFLICT）。 */
  get isBizKeyConflict(): boolean {
    return this.httpStatus === 422 && this.reason === "BIZ_KEY_CONFLICT";
  }

  /** 版本过期（409 + 4106）：刷新详情后重试。 */
  get isStaleVersion(): boolean {
    return this.httpStatus === 409 && this.code === 4106;
  }

  /** 同键首次仍在处理（409 + 4202 + IDEMPOTENCY_IN_PROGRESS）：退避重试。 */
  get isIdempotencyInProgress(): boolean {
    return this.httpStatus === 409 && this.reason === "IDEMPOTENCY_IN_PROGRESS";
  }
}

/** 真实 HTTP 403：无权限或数据范围越权（不是"空数据"）。 */
export class ForbiddenError extends ApiError {
  constructor(message: string, data: ApiErrorData = null) {
    super(403, 403, message, data);
    this.name = "ForbiddenError";
  }
}

/** 真实 HTTP 401 且刷新失败：会话结束。 */
export class UnauthorizedError extends ApiError {
  constructor(message = "登录已过期，请重新登录") {
    super(401, 401, message, null);
    this.name = "UnauthorizedError";
  }
}

/** 网络层失败（断网、DNS、CORS、超时）：与"业务拒绝"区分，提示重试。 */
export class NetworkError extends Error {
  constructor(message = "网络异常，请检查连接后重试") {
    super(message);
    this.name = "NetworkError";
  }
}

export function isApiError(error: unknown): error is ApiError {
  return error instanceof ApiError;
}

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError || error instanceof NetworkError) {
    return error.message;
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return "发生未知错误";
}
