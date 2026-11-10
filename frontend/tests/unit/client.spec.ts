import { beforeEach, describe, expect, it, vi } from "vitest";
import { request, requestBlob } from "@/api/client";
import { ApiError, ForbiddenError, NetworkError, UnauthorizedError } from "@/api/errors";
import { clearTokens, getTokens, setTokens } from "@/api/session";

function response(status: number, body: unknown): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: new Headers(),
    text: async () => JSON.stringify(body),
    json: async () => body
  } as unknown as Response;
}

function emptyResponse(status: number): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: new Headers(),
    text: async () => ""
  } as unknown as Response;
}

describe("api client", () => {
  beforeEach(() => {
    sessionStorage.clear();
    vi.restoreAllMocks();
  });

  it("成功响应返回 data，并携带 Bearer 令牌与幂等键", async () => {
    setTokens({ accessToken: "access-1", refreshToken: "refresh-1" });
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(response(200, { code: 0, msg: "ok", data: { id: 7 } }));

    const data = await request<{ id: number }>("/orders/7", { idempotencyKey: "idem-key-0001" });

    expect(data.id).toBe(7);
    const [url, init] = fetchMock.mock.calls[0]!;
    expect(String(url)).toBe("/api/orders/7");
    const headers = (init as RequestInit).headers as Headers;
    expect(headers.get("Authorization")).toBe("Bearer access-1");
    expect(headers.get("Idempotency-Key")).toBe("idem-key-0001");
  });

  it("数组查询参数重复追加（status=10&status=20）", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(response(200, { code: 0, msg: "ok", data: null }));
    await request("/orders", { query: { status: [10, 20], size: 20, empty: "" } });
    expect(String(fetchMock.mock.calls[0]![0])).toBe("/api/orders?status=10&status=20&size=20");
  });

  it("业务码非 0 -> ApiError（带 code/data/reason）", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      response(200, { code: 4201, msg: "库存不足", data: { partId: 1 } })
    );
    await expect(request("/orders/1/parts/reservations", { method: "POST" })).rejects.toMatchObject({
      code: 4201,
      message: "库存不足",
      data: { partId: 1 }
    });
  });

  it("HTTP 403 -> ForbiddenError（不是空数据）", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(response(403, { code: 403, msg: "无权访问", data: null }));
    await expect(request("/orders/1")).rejects.toBeInstanceOf(ForbiddenError);
  });

  it("网络失败 -> NetworkError", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new TypeError("Failed to fetch"));
    await expect(request("/orders/1")).rejects.toBeInstanceOf(NetworkError);
  });

  it("401 -> 单飞续期后重放原请求（并发只发一次 refresh）", async () => {
    setTokens({ accessToken: "old", refreshToken: "refresh-1" });
    let refreshCalls = 0;
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url === "/api/auth/refresh") {
        refreshCalls += 1;
        await new Promise((resolve) => setTimeout(resolve, 10));
        return response(200, {
          code: 0,
          msg: "ok",
          data: { accessToken: "new-access", refreshToken: "new-refresh", expiresIn: 1800 }
        });
      }
      const auth = (init?.headers as Headers | undefined)?.get("Authorization");
      if (auth === "Bearer old") {
        return response(401, { code: 401, msg: "expired", data: null });
      }
      return response(200, { code: 0, msg: "ok", data: { url } });
    });

    const results = await Promise.all([request<{ url: string }>("/orders/1"), request<{ url: string }>("/orders/2")]);
    expect(results).toHaveLength(2);
    expect(refreshCalls).toBe(1);
    expect(getTokens()?.accessToken).toBe("new-access");
    expect(fetchMock.mock.calls.filter((call) => String(call[0]) === "/api/auth/refresh")).toHaveLength(1);
  });

  it("续期失败 -> UnauthorizedError、清空令牌并派发 session-expired", async () => {
    setTokens({ accessToken: "old", refreshToken: "refresh-1" });
    const events: Event[] = [];
    const listener = (event: Event): void => {
      events.push(event);
    };
    window.addEventListener("wxxm:session-expired", listener);
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      if (String(input) === "/api/auth/refresh") {
        return response(401, { code: 401, msg: "refresh expired", data: null });
      }
      return response(401, { code: 401, msg: "expired", data: null });
    });

    await expect(request("/orders/1")).rejects.toBeInstanceOf(UnauthorizedError);
    expect(getTokens()).toBeNull();
    expect(events.length).toBe(1);
    window.removeEventListener("wxxm:session-expired", listener);
  });

  it("明文报告正文走 rawText，不解析 JSON 信封", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue({
      ok: true,
      status: 200,
      text: async () => "<html>report</html>"
    } as unknown as Response);
    const html = await request<string>("/reports/1/content", { rawText: true });
    expect(html).toContain("report");
  });

  it("401 且无 refresh token 直接抛 UnauthorizedError", async () => {
    clearTokens();
    vi.spyOn(globalThis, "fetch").mockResolvedValue(emptyResponse(401));
    await expect(request("/orders/1")).rejects.toBeInstanceOf(UnauthorizedError);
  });

  it("ApiError 的并发分支判据不依赖文案", () => {
    const stale = new ApiError(4106, 409, "版本过期", { currentVersion: 3 });
    expect(stale.isStaleVersion).toBe(true);
    const inProgress = new ApiError(4202, 409, "处理中", { reason: "IDEMPOTENCY_IN_PROGRESS" });
    expect(inProgress.isIdempotencyInProgress).toBe(true);
    const reused = new ApiError(4202, 422, "键重复", { reason: "IDEMPOTENCY_KEY_REUSED" });
    expect(reused.isIdempotencyKeyReused).toBe(true);
  });

  it("FormData 上传不手写 Content-Type（否则 multipart boundary 丢失）", async () => {
    setTokens({ accessToken: "access-1", refreshToken: "refresh-1" });
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      response(200, { code: 0, msg: "ok", data: { attachmentId: 9 } })
    );
    const form = new FormData();
    form.append("file", new Blob(["x"], { type: "image/png" }), "a.png");
    form.append("bizType", "1");

    await request("/attachments", { method: "POST", body: form });

    const init = fetchMock.mock.calls[0]![1] as RequestInit;
    const headers = init.headers as Headers;
    // 交给浏览器自动带 boundary；显式设置会破坏 multipart 解析
    expect(headers.get("Content-Type")).toBeNull();
    expect(init.body).toBeInstanceOf(FormData);
  });

  it("requestBlob 从 Content-Disposition 解析文件名，403 转 ForbiddenError", async () => {
    setTokens({ accessToken: "access-1", refreshToken: "refresh-1" });
    vi.spyOn(globalThis, "fetch").mockResolvedValue({
      ok: true,
      status: 200,
      headers: new Headers({ "Content-Disposition": "attachment; filename*=UTF-8''%E7%AD%BE%E5%90%8D.png" }),
      blob: async () => new Blob(["png"], { type: "image/png" })
    } as unknown as Response);

    const result = await requestBlob("/attachments/9");
    expect(result.fileName).toBe("签名.png");

    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      response(403, { code: 403, msg: "暂存附件仅上传人本人可见", data: null })
    );
    await expect(requestBlob("/attachments/9")).rejects.toBeInstanceOf(ForbiddenError);
  });
});
