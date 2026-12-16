import { expect, type Page, type APIRequestContext, request } from "@playwright/test";
import path from "node:path";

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

export function evidencePath(...segments: string[]): string {
  return path.resolve(process.env.WXXM_E2E_EVIDENCE_DIR ?? "../_logs/e2e-evidence", ...segments);
}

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

/**
 * 以指定账号在浏览器里真实登录（多角色场景用）。
 *
 * <p>**为什么需要它**：`NFF_CLOSE` 的审批要求"审批人 ≠ 申请人"，两个角色必须是两个真实主体；
 * 用同一个 `admin` 会话既当申请人又当审批人，会被服务端 `4107`（自审）正确拒绝——
 * 那不是绕过，而是被测规则本身。
 */
export async function loginAs(page: Page, username: string): Promise<void> {
  await page.goto("/login", { waitUntil: "domcontentloaded" });
  await page.locator("#login-username").fill(username);
  await page.locator("#login-password").fill(PASSWORD!);
  await page.locator("button[type=submit]").click();
  // 七角色工作台的标题不同（客服/技师/质检…），不能再用固定“运营总览”当登录成功判据。
  await expect(page.locator(".topbar")).toBeVisible({ timeout: 20_000 });
  await expect(page.locator("#main-content h1").first()).toBeVisible({ timeout: 20_000 });
}

/**
 * 以指定账号取一个**独立**的 API 上下文（走真实 `/auth/login`，不注入 token）。
 *
 * <p>与 {@link apiContext} 的区别：后者复用页面会话的令牌（单角色）；本函数用于"另一个主体"
 * 在后台完成其职责（技师提诊断、主管批审批），全部经真接口与真权限，不做数据库直改。
 */
export async function apiFor(username: string): Promise<APIRequestContext> {
  const base = process.env.WXXM_WEB_URL ?? "http://127.0.0.1:5174";
  const context = await request.newContext({ baseURL: base });
  const response = await context.post("/api/auth/login", {
    data: { username, password: PASSWORD }
  });
  if (!response.ok()) {
    throw new Error(`账号 ${username} 登录失败：HTTP ${response.status()}`);
  }
  const body = (await response.json()) as { code: number; data?: { accessToken?: string } };
  if (body.code !== 0 || !body.data?.accessToken) {
    throw new Error(`账号 ${username} 登录业务码异常：${body.code}`);
  }
  return request.newContext({
    baseURL: base,
    extraHTTPHeaders: { Authorization: `Bearer ${body.data.accessToken}` }
  });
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
    baseURL: new URL(page.url()).origin,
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
  const response = await api.post("/api/orders", {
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
  const response = await api.get(`/api/orders/${orderId}`);
  expect(response.ok(), `读详情失败：${response.status()}`).toBeTruthy();
  const body = (await response.json()) as { code: number; data: Record<string, unknown> };
  expect(body.code).toBe(0);
  return body.data;
}

/** 推进工单到指定状态所需的最小动作序列（只做 E2E 真正需要的几步）。 */
export async function startDiagnosis(api: APIRequestContext, orderId: number, suffix: string): Promise<void> {
  const detail = await orderDetail(api, orderId);
  const version = detail.version as number;
  const response = await api.post(`/api/orders/${orderId}/actions`, {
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

// ============================================================ 业务前置推进
// 说明：E2E 的"被测对象"是**前端的写操作交互**，不是后端状态机（后端已有 214 条集成测试）。
// 因此前置状态用 API 快速推进，页面只做被测动作 —— 这样失败原因不会被前置步骤的噪音淹没。

async function postAction(
  api: APIRequestContext,
  orderId: number,
  action: string,
  payload: Record<string, unknown>,
  suffix: string
): Promise<void> {
  const detail = await orderDetail(api, orderId);
  const response = await api.post(`/api/orders/${orderId}/actions`, {
    headers: { "Idempotency-Key": `e2e-${action}-${suffix}` },
    data: {
      action,
      expectedVersion: detail.version as number,
      payload,
      // requestId 上限 32 位：动作码可能很长（SUBMIT_DIAGNOSIS），必须截断
      requestId: `req-${action.slice(0, 8).toLowerCase()}-${suffix.slice(-8)}`
    }
  });
  const body = (await response.json()) as { code: number; msg: string };
  expect(response.ok(), `${action} HTTP 失败：${body.msg}`).toBeTruthy();
  expect(body.code, `${action} 业务码`).toBe(0);
}

/** 建单 → 诊断 → 保修裁决 → SUBMIT_DIAGNOSIS，停在 S30（待客户确认）。 */
export async function advanceToQuoting(
  api: APIRequestContext,
  order: CreatedOrder,
  suffix: string
): Promise<{ quoteStatus: number }> {
  await startDiagnosis(api, order.orderId, suffix);

  const diagnosis = await api.post(`/api/orders/${order.orderId}/diagnoses`, {
    headers: { "Idempotency-Key": `e2e-diag-${suffix}` },
    data: {
      faultType: "POWER",
      result: "REPAIRABLE",
      symptom: "E2E：按下电源无反应",
      rootCause: "电源键微动开关断裂",
      suggestedAction: "更换电源键组件",
      qcRequired: true,
      requestId: `req-e2e-diag-${suffix}`
    }
  });
  const diagnosisBody = (await diagnosis.json()) as { code: number; data: { revisionId: number } };
  expect(diagnosisBody.code, "提交诊断业务码").toBe(0);

  const detail = await orderDetail(api, order.orderId);
  const decision = await api.post(`/api/orders/${order.orderId}/warranty-decisions`, {
    headers: { "Idempotency-Key": `e2e-warranty-${suffix}` },
    data: {
      decision: "IN_WARRANTY",
      reason: "E2E：购机 2026-06-01，整机保修 24 个月，判定在保",
      expectedVersion: detail.version as number,
      requestId: `req-e2e-warranty-${suffix}`
    }
  });
  const decisionBody = (await decision.json()) as { code: number };
  expect(decisionBody.code, "保修裁决业务码").toBe(0);

  await postAction(api, order.orderId, "SUBMIT_DIAGNOSIS",
    { diagnosisRevisionId: diagnosisBody.data.revisionId }, suffix);
  return { quoteStatus: 0 };
}

/** 在 S30 建报价并发送（页面测"发送/确认"时用它把状态备好）。 */
export async function createAndSendQuote(
  api: APIRequestContext,
  order: CreatedOrder,
  suffix: string
): Promise<{ versionId: number; snapshotHash: string }> {
  const detail = await orderDetail(api, order.orderId);
  const created = await api.post(`/api/orders/${order.orderId}/quotes`, {
    headers: { "Idempotency-Key": `e2e-quote-${suffix}` },
    data: {
      items: [{ itemType: 1, name: "更换电源键组件", unit: "个", unitPrice: "120.00", qty: "1.00" }],
      taxRate: "0.13",
      expectedVersion: detail.version as number,
      requestId: `req-e2e-quote-${suffix}`
    }
  });
  const createdBody = (await created.json()) as {
    code: number;
    data: { versionId: number; snapshotHash: string };
  };
  expect(createdBody.code, "建报价业务码").toBe(0);

  const afterCreate = await orderDetail(api, order.orderId);
  const sent = await api.post(`/api/orders/${order.orderId}/quotes/${createdBody.data.versionId}/send`, {
    headers: { "Idempotency-Key": `e2e-send-${suffix}` },
    data: { expectedVersion: afterCreate.version as number, requestId: `req-e2e-send-${suffix}` }
  });
  const sentBody = (await sent.json()) as { code: number };
  expect(sentBody.code, "发送报价业务码").toBe(0);
  return createdBody.data;
}

/** 推进到 S40（维修中）。调用方只需建单，本函数会自己补齐 S30 前置。 */
export async function advanceToRepairing(
  api: APIRequestContext,
  order: CreatedOrder,
  suffix: string
): Promise<void> {
  await advanceToQuoting(api, order, suffix);
  const quote = await createAndSendQuote(api, order, suffix);
  await postAction(api, order.orderId, "CONFIRM_QUOTE",
    { quoteVersionId: quote.versionId, snapshotHash: quote.snapshotHash }, suffix);
}

/** 推进到 S50（待质检）。 */
export async function advanceToQcPending(
  api: APIRequestContext,
  order: CreatedOrder,
  suffix: string
): Promise<void> {
  await advanceToRepairing(api, order, suffix);
  await postAction(api, order.orderId, "COMPLETE_REPAIR",
    { repairNote: "E2E：更换电源键组件，通电测试正常" }, suffix);
}

/** 通过四项质检，停在 S60（待交付）。 */
export async function advanceToReady(
  api: APIRequestContext,
  order: CreatedOrder,
  suffix: string
): Promise<void> {
  await advanceToQcPending(api, order, suffix);
  const response = await api.post(`/api/orders/${order.orderId}/qc`, {
    headers: { "Idempotency-Key": `e2e-qc-${suffix}` },
    data: {
      items: [
        { checkCode: "APPEARANCE", checkName: "外观检查", conclusion: "PASS" },
        { checkCode: "FUNCTION", checkName: "功能检查", conclusion: "PASS" },
        { checkCode: "BATTERY", checkName: "电池检查", conclusion: "PASS" },
        { checkCode: "SCREEN", checkName: "屏幕检查", conclusion: "PASS" }
      ],
      remark: "E2E：全项合格",
      requestId: `req-e2e-qc-${suffix}`
    }
  });
  const body = (await response.json()) as { code: number; msg: string; data: { qcCheckId: number } };
  expect(body.code, `提交质检失败：${body.msg}`).toBe(0);
  await postAction(api, order.orderId, "PASS_QC", { qcCheckId: body.data.qcCheckId }, suffix);
}

/** 在隔离库准备可打开签收弹窗的订单，不实际交付。 */
export async function createReadyOrderWithSignature(api: APIRequestContext): Promise<CreatedOrder> {
  const suffix = uniqueSuffix();
  const order = await createOrder(api, suffix);
  await advanceToReady(api, order, suffix);
  const signature = await api.post("/api/attachments", {
    multipart: {
      file: {
        name: `e2e-signature-${suffix}.png`,
        mimeType: "image/png",
        buffer: Buffer.from(
          "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
          "base64"
        )
      },
      bizType: "3",
      bizId: String(order.orderId)
    }
  });
  const body = (await signature.json()) as { code: number; msg: string };
  expect(body.code, `上传交付签收凭证失败：${body.msg}`).toBe(0);
  return order;
}

/** 推进到 S80（已取消）—— 售后事件的合法载体之一。 */
export async function advanceToCancelled(
  api: APIRequestContext,
  order: CreatedOrder,
  suffix: string
): Promise<void> {
  await postAction(api, order.orderId, "CANCEL_EARLY",
    { reason: "E2E：客户当场放弃维修", cancelReasonCode: 2, secondConfirm: true }, suffix);
}

/** 读某单的报价版本列表（服务端事实）。 */
export async function listQuotes(
  api: APIRequestContext,
  orderId: number
): Promise<Array<Record<string, unknown>>> {
  const response = await api.get(`/api/orders/${orderId}/quotes`, { params: { current: 1, size: 20 } });
  const body = (await response.json()) as { code: number; data: { records: Array<Record<string, unknown>> } };
  expect(body.code).toBe(0);
  return body.data.records;
}

/** 读某单的售后事件（服务端事实）。 */
export async function listCases(
  api: APIRequestContext,
  orderId: number
): Promise<Array<Record<string, unknown>>> {
  const response = await api.get(`/api/after-sales-cases/by-order/${orderId}`);
  const body = (await response.json()) as { code: number; data: Array<Record<string, unknown>> };
  expect(body.code).toBe(0);
  return body.data;
}
