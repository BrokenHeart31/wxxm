import { expect, type Page, type APIRequestContext, request } from "@playwright/test";

/**
 * E2E 公共设施（`T-P303`）。
 *
 * <p>**三条不能省的纪律**：
 * <ol>
 *   <li>**数据自建**：不依赖固定工单 id，每次用时间戳生成唯一的客户手机号/设备 SN，
 *       跑完不影响既有演示数据（也不假设库里是空的）；</li>
 *   <li>**服务端为权威**：金额、状态、库存的断言一律走真实 API 读取，不相信页面文本；</li>
 *   <li>**不 sleep 等状态**：一律用 `expect.poll` / `waitFor` 等真实条件（网络或 DOM）。</li>
 * </ol>
 */

export const PASSWORD = process.env.WXXM_DEV_PASSWORD;
export const USERNAME = process.env.WXXM_DEV_USERS?.split(",")[0] ?? "admin";

if (!PASSWORD) {
  throw new Error("缺少 WXXM_DEV_PASSWORD（只从环境变量读取，不写进代码/日志）");
}

/** 真实登录（走登录页，不是注入 token）。 */
export async function login(page: Page): Promise<void> {
  await page.goto("/login", { waitUntil: "domcontentloaded" });
  await page.locator("#login-username").fill(USERNAME);
  await page.locator("#login-password").fill(PASSWORD);
  await page.locator("button[type=submit]").click();
  await expect(page.getByRole("heading", { name: "运营总览" })).toBeVisible({ timeout: 20_000 });
}

/** 从 sessionStorage 取当前 access token，用于独立 API 断言。 */
export async function accessToken(page: Page): Promise<string> {
  const token = await page.evaluate(() => window.sessionStorage.getItem("wxxm.access_token"));
  if (!token) {
    throw new Error("sessionStorage 里没有 access token：登录流程可能已变更");
  }
  return token;
}

/**
 * 建一个带鉴权的 API 上下文 —— 断言"库里到底变成什么"用它，而不是读页面文本。
 *
 * <p>注意：`request.newContext` 不共享页面 cookie，必须显式带 `Authorization`
 * （本项目令牌在 sessionStorage，不在 cookie 里）。
 */
export async function apiContext(page: Page): Promise<APIRequestContext> {
  const token = await accessToken(page);
  return request.newContext({
    baseURL: `${new URL(page.url()).origin}/api`,
    extraHTTPHeaders: { Authorization: `Bearer ${token}` }
  });
}

/** 唯一后缀：保证客户手机号/设备 SN 在多次运行之间不冲突。 */
export function uniqueSuffix(): string {
  return `${Date.now().toString().slice(-8)}${Math.floor(Math.random() * 90 + 10)}`;
}

export interface CreatedOrder {
  orderId: number;
  orderNo: string;
}

/** 通过 API 建一张工单（E2E 的起点数据），返回真实 id。 */
export async function createOrder(api: APIRequestContext, suffix: string): Promise<CreatedOrder> {
  const response = await api.post("/orders", {
    headers: { "Idempotency-Key": `e2e-order-${suffix}` },
    data: {
      customer: { name: `E2E 客户 ${suffix}`, phone: `139${suffix.slice(0, 8)}`, type: 1 },
      device: {
        brand: "E2E",
        model: "Model-" + suffix,
        sn: `E2E-SN-${suffix}`,
        purchaseDate: "2026-06-01",
        purchaseChannel: "JD",
        warrantyMonths: 24
      },
      faultDesc: `E2E 用例：屏幕闪烁（${suffix}）`,
      requestId: `req-e2e-${suffix}`
    }
  });
  expect(response.ok(), `建单失败：${response.status()} ${await response.text()}`).toBeTruthy();
  const body = (await response.json()) as { code: number; data: CreatedOrder };
  expect(body.code, "建单业务码").toBe(0);
  return body.data;
}

/** 读工单详情（服务端事实）。 */
export async function orderDetail(api: APIRequestContext, orderId: number): Promise<Record<string, unknown>> {
  const response = await api.get(`/orders/${orderId}`);
  expect(response.ok(), `读详情失败：${response.status()}`).toBeTruthy();
  const body = (await response.json()) as { code: number; data: Record<string, unknown> };
  expect(body.code).toBe(0);
  return body.data;
}

/** 推进工单到指定状态所需的最小动作序列（只做 E2E 真正需要的几步）。 */
export async function startDiagnosis(api: APIRequestContext, orderId: number, suffix: string): Promise<void> {
  const detail = await orderDetail(api, orderId);
  const version = detail.version as number;
  const response = await api.post(`/orders/${orderId}/actions`, {
    headers: { "Idempotency-Key": `e2e-start-${suffix}` },
    data: {
      action: "START_DIAGNOSIS",
      expectedVersion: version,
      payload: {},
      requestId: `req-e2e-start-${suffix}`
    }
  });
  expect(response.ok()).toBeTruthy();
  const body = (await response.json()) as { code: number };
  expect(body.code, "START_DIAGNOSIS 业务码").toBe(0);
}
