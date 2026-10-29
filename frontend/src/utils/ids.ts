/** 请求标识与幂等键的客户端生成（格式与后端校验一致）。 */

/** requestId：8~32 位，[A-Za-z0-9_-]。 */
export function newRequestId(): string {
  const random = Math.random().toString(36).slice(2, 10);
  const time = Date.now().toString(36);
  return `req-${time}-${random}`.slice(0, 32);
}

/** Idempotency-Key：8~64 位，[A-Za-z0-9_-]（UUID 去横线）。 */
export function newIdempotencyKey(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return crypto.randomUUID().replace(/-/g, "");
  }
  return `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 18)}`.slice(0, 32);
}
