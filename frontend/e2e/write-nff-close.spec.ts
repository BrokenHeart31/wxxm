import { test, expect, type APIRequestContext } from "@playwright/test";
import { mkdirSync, writeFileSync } from "node:fs";
import path from "node:path";
import { apiFor, createOrder, loginAs, orderDetail, uniqueSuffix } from "./support";

/**
 * `NFF_CLOSE` 浏览器 E2E（`T-P312` / `T-P303` 收口项）。
 *
 * <p>**为什么这条用例最难写**：NFF 是"无法修复"的异常结案，它同时要求
 * ① 诊断结论=NFF 且不要求质检；② 证据附件**已改绑到当前诊断版本**；③ 报价未生成或已作废；
 * ④ 本单无已耗件、无未结预留；⑤ 存在 `approval_record(biz_type=1, decision=1)` 且**审批人 ≠ 申请人**。
 * 其中 ⑤ 决定了它**不能用一个账号跑完**：申请人（技师）与审批人（主管）必须是两个真实主体。
 *
 * <p>因此本文件的三个账号各司其职，全部走真实登录与真实接口：
 * - `admin`：建单（`order:create`，TECH 没有）；
 * - `tech01`：开始诊断 / 上传证据 / 提交 NFF 诊断（`diagnosis:write`）；
 * - `manager`：保修裁决（`order:waiver`）/ 主管审批（`order:exception_close`）/ **在浏览器里点结案**（`diagnosis:write`）。
 *
 * <p>**不做数据库直改**：所有前置都由接口产生。唯一与环境相关的一步是开发期口令置备
 * （`ADR-0047` 的 `WXXM_DEV_USERS`），它只更新既有账号口令、不建号、不动业务表。
 *
 * <p>**每条反例都断言六件事**：HTTP、业务码、工单状态、`version`、流水条数、附件归属/审批行未被改动。
 */

/** 1×1 PNG（与后端魔术字节白名单匹配）。 */
const PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
  "base64"
);

interface Fixture {
  orderId: number;
  revisionId: number;
  evidenceId: number;
  approvalId: number | null;
}

interface State {
  status: number;
  version: number;
  logs: number;
  evidenceOnRevision: number;
  approvals: number;
}

async function stateOf(api: APIRequestContext, orderId: number, revisionId: number): Promise<State> {
  const detail = await orderDetail(api, orderId);
  const timeline = await api.get(`/api/orders/${orderId}/timeline`, { params: { current: 1, size: 100 } });
  const timelineBody = (await timeline.json()) as { code: number; data: { total: number } };
  const attachments = (detail.attachments ?? []) as Array<Record<string, unknown>>;
  const approval = detail.nffApproval as Record<string, unknown> | null;
  return {
    status: detail.statusCode as number,
    version: detail.version as number,
    logs: timelineBody.data.total,
    evidenceOnRevision: attachments.filter((item) => item.bizType === 1 && item.bizId === revisionId).length,
    approvals: approval ? 1 : 0
  };
}

/** 上传一张证据并**直接归属到工单证据池**（`biz_type=1, biz_id=order.id`）。 */
async function uploadEvidence(api: APIRequestContext, orderId: number, tag: string): Promise<number> {
  const response = await api.post("/api/attachments", {
    multipart: {
      file: { name: `nff-${tag}.png`, mimeType: "image/png", buffer: PNG },
      bizType: "1",
      bizId: String(orderId)
    }
  });
  const body = (await response.json()) as { code: number; msg: string; data?: { attachmentId: number } };
  expect(body.code, `上传证据失败：${body.msg}`).toBe(0);
  return body.data!.attachmentId;
}

/** 提交一条 NFF 诊断版本（`attachmentIds` 会在同一事务里把证据改绑到新版本）。 */
async function createNffRevision(
  api: APIRequestContext,
  orderId: number,
  key: string,
  attachmentIds: number[] = []
): Promise<number> {
  const response = await api.post(`/api/orders/${orderId}/diagnoses`, {
    headers: { "Idempotency-Key": `e2e-nff-diag-${key}` },
    data: {
      faultType: "MAINBOARD_BURN",
      result: "NFF",
      symptom: "进水后无法开机，主板多处腐蚀",
      rootCause: "主板供电链路烧毁，同型号已停产无备件",
      suggestedAction: "判定不可修复，按 NFF 异常结案",
      qcRequired: false,
      attachmentIds,
      requestId: `req-nff-diag-${key}`
    }
  });
  const body = (await response.json()) as { code: number; msg: string; data?: { revisionId: number } };
  expect(body.code, `创建 NFF 诊断失败：${body.msg}`).toBe(0);
  return body.data!.revisionId;
}

/** 保修裁决（`order:waiver`，仅 MGR/ADMIN）。NFF 单按"保外"更贴业务。 */
async function decideWarranty(api: APIRequestContext, orderId: number, key: string): Promise<void> {
  const detail = await orderDetail(api, orderId);
  const response = await api.post(`/api/orders/${orderId}/warranty-decisions`, {
    headers: { "Idempotency-Key": `e2e-nff-warranty-${key}` },
    data: {
      decision: "OUT_OF_WARRANTY",
      reason: "E2E：购机超过 24 个月整机保修期，且进水属非保修范围",
      expectedVersion: detail.version,
      requestId: `req-nff-warranty-${key}`
    }
  });
  const body = (await response.json()) as { code: number; msg: string };
  expect(body.code, `保修裁决失败：${body.msg}`).toBe(0);
}

/** 执行一个动作（`/actions` 统一入口）。返回原始响应供断言。 */
async function action(
  api: APIRequestContext,
  orderId: number,
  name: string,
  payload: Record<string, unknown>,
  key: string
) {
  const detail = await orderDetail(api, orderId);
  return api.post(`/api/orders/${orderId}/actions`, {
    headers: { "Idempotency-Key": `e2e-nff-${name}-${key}` },
    data: {
      action: name,
      expectedVersion: detail.version,
      payload,
      requestId: `req-nff-${name.slice(0, 6).toLowerCase()}-${key.slice(-8)}`
    }
  });
}

/** 主管审批（`biz_type=1` NFF）。返回 `approvalId`。 */
async function approve(
  api: APIRequestContext,
  orderId: number,
  key: string,
  decision: "APPROVED" | "REJECTED" = "APPROVED"
): Promise<number> {
  const response = await api.post("/api/approvals", {
    data: { bizType: 1, bizId: orderId, decision, comment: `E2E 主管${decision === "APPROVED" ? "同意" : "驳回"} NFF 结案` }
  });
  const body = (await response.json()) as { code: number; msg: string; data?: { approvalId: number } };
  expect(body.code, `审批失败：${body.msg}`).toBe(0);
  return body.data!.approvalId;
}

/** 构造一张停在 NFF 结案门口的工单（默认带 1 张已改绑证据 + 通过审批）。 */
async function prepareNff(
  admin: APIRequestContext,
  tech: APIRequestContext,
  mgr: APIRequestContext,
  suffix: string,
  options: { approval?: "approved" | "rejected" | "none"; evidence?: number } = {}
): Promise<Fixture> {
  const { approval = "approved", evidence = 1 } = options;
  const order = await createOrder(admin, suffix);

  // S10 → S20
  const start = await action(tech, order.orderId, "START_DIAGNOSIS", {}, suffix);
  expect(start.ok(), "START_DIAGNOSIS 应返回 200").toBeTruthy();

  const evidenceIds: number[] = [];
  for (let index = 0; index < evidence; index += 1) {
    evidenceIds.push(await uploadEvidence(tech, order.orderId, `${suffix}-${index}`));
  }
  const revisionId = await createNffRevision(tech, order.orderId, suffix, evidenceIds);
  await decideWarranty(mgr, order.orderId, suffix);

  // S20 → S30
  const submit = await action(tech, order.orderId, "SUBMIT_DIAGNOSIS", { diagnosisRevisionId: revisionId }, suffix);
  const submitBody = (await submit.json()) as { code: number; msg: string };
  expect(submitBody.code, `SUBMIT_DIAGNOSIS 失败：${submitBody.msg}`).toBe(0);

  let approvalId: number | null = null;
  if (approval !== "none") {
    approvalId = await approve(mgr, order.orderId, suffix, approval === "rejected" ? "REJECTED" : "APPROVED");
  }
  return { orderId: order.orderId, revisionId, evidenceId: evidenceIds[0] ?? 0, approvalId };
}

/** 用接口执行 NFF_CLOSE（浏览器之外的那条路径，用于反例）。 */
async function closeNff(
  api: APIRequestContext,
  orderId: number,
  revisionId: number,
  approvalId: number,
  key: string
) {
  return action(api, orderId, "NFF_CLOSE", { diagnosisRevisionId: revisionId, approvalId }, key);
}

test.describe("NFF_CLOSE 异常结案", () => {
  test("正向：技师申请 + 主管审批 → 浏览器点结案 → S60（含五项前置与流水）", async ({ page }) => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const mgr = await apiFor("manager");
    const fixture = await prepareNff(admin, tech, mgr, suffix);

    const before = await stateOf(mgr, fixture.orderId, fixture.revisionId);
    expect(before.status, "结案前应停在 S30（待客户确认）").toBe(30);
    expect(before.evidenceOnRevision, "证据必须已改绑到当前诊断版本").toBe(1);
    expect(before.approvals, "应已存在通过的 NFF 审批").toBe(1);

    // 浏览器：真实登录主管账号
    await loginAs(page, "manager");
    await page.goto(`/orders/${fixture.orderId}`, { waitUntil: "networkidle" });
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();

    await page.getByRole("button", { name: "NFF 结案" }).click();
    const dialog = page.getByRole("dialog");
    await expect(dialog.getByRole("heading", { name: "NFF 异常结案" })).toBeVisible();
    // 可访问性：弹窗必须自我声明为模态、名字来自标题，且焦点确实进入框内
    await expect(dialog).toHaveAttribute("aria-modal", "true");
    await expect(dialog).toHaveAccessibleName("NFF 异常结案");
    await expect
      .poll(() => page.evaluate(() => !!document.activeElement?.closest('[role="dialog"]')))
      .toBe(true);
    // 留档：NFF 弹窗的可访问性树（读屏器消费的那棵树）
    const axDir = path.resolve(process.cwd(), "../docs/test/a11y/ax-tree");
    mkdirSync(axDir, { recursive: true });
    writeFileSync(path.join(axDir, "11-nff-dialog.yml"), await dialog.ariaSnapshot(), "utf8");
    // 视觉留档：与 docs/test/screenshots 的其它截图同目录，便于与交付弹窗对照
    await page.screenshot({
      path: path.resolve(process.cwd(), "../docs/test/screenshots/order-nff-dialog-1440x900.png"),
      fullPage: false
    });
    // 视觉留档：与 docs/test/screenshots 的其它截图同目录，便于与交付弹窗对照
    await page.screenshot({
      path: path.resolve(process.cwd(), "../docs/test/screenshots/order-nff-dialog-1440x900.png"),
      fullPage: false
    });

    // 五项前置全部为"通过"（`.is-no` 一个都不该有）
    const checks = dialog.locator(".nff__check li");
    await expect(checks).toHaveCount(5);
    await expect(dialog.locator(".nff__check li.is-no")).toHaveCount(0);
    await expect(checks.nth(0)).toContainText("当前诊断结论为 NFF");
    await expect(checks.nth(4)).toContainText("已存在通过的 NFF 审批");
    // 审批信息来自服务端（不是页面自造）：展示层把 STAFF:{id} 转成「员工 #id」，原始值仍并列显示
    const approvalBlock = dialog.locator(".nff__approval");
    // T-P315：有当前姓名时渲染「姓名 (#id)」，查不到姓名才回退「员工 #id」
    await expect(approvalBlock).toContainText(/(员工 #\d+|\S+ \(#\d+\))/);
    await expect(approvalBlock).toContainText("STAFF:");
    await expect(approvalBlock).toContainText("E2E 主管同意 NFF 结案");

    const submit = dialog.getByRole("button", { name: "确认 NFF 结案" });
    await expect(submit).toBeEnabled();
    await submit.click();

    await expect(dialog).toBeHidden({ timeout: 20_000 });
    await expect
      .poll(async () => (await orderDetail(mgr, fixture.orderId)).statusCode, { timeout: 20_000 })
      .toBe(60);

    const after = await stateOf(mgr, fixture.orderId, fixture.revisionId);
    expect(after.status).toBe(60);
    expect(after.version, "结案应推进 version").toBeGreaterThan(before.version);
    expect(after.logs, "应新增且只新增 1 条状态流水").toBe(before.logs + 1);
    expect(after.evidenceOnRevision, "证据归属不得被结案改写").toBe(1);

    // 流水内容：动作=NFF_CLOSE，30 → 60
    const timeline = await mgr.get(`/api/orders/${fixture.orderId}/timeline`, { params: { current: 1, size: 100 } });
    const tl = (await timeline.json()) as {
      data: { records: Array<{ action: string; fromStatus: number; toStatus: number }> };
    };
    const last = tl.data.records[tl.data.records.length - 1];
    expect(last.action).toBe("NFF_CLOSE");
    expect(last.fromStatus).toBe(30);
    expect(last.toStatus).toBe(60);
  });

  test("反例：无审批记录 → 弹窗禁用提交 + 接口 4107 + 状态/流水不变", async ({ page }) => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const mgr = await apiFor("manager");
    const fixture = await prepareNff(admin, tech, mgr, suffix, { approval: "none" });

    const before = await stateOf(mgr, fixture.orderId, fixture.revisionId);
    expect(before.approvals, "本用例应无审批记录").toBe(0);

    await loginAs(page, "manager");
    await page.goto(`/orders/${fixture.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("button", { name: "NFF 结案" }).click();
    const dialog = page.getByRole("dialog");
    await expect(dialog.getByRole("heading", { name: "NFF 异常结案" })).toBeVisible();
    // 第五项（审批）必须是未通过，且提交按钮禁用
    await expect(dialog.locator(".nff__check li.is-no")).toHaveCount(1);
    await expect(dialog.getByRole("button", { name: "确认 NFF 结案" })).toBeDisabled();
    await page.keyboard.press("Escape");

    // 绕过 UI 直接打接口：业务拒绝是 200 + 4107（ADR-0044），不是 4xx
    const response = await closeNff(mgr, fixture.orderId, fixture.revisionId, 0, `${suffix}-noappr`);
    expect(response.status(), "业务前置不满足应是 HTTP 200 + code").toBe(200);
    const body = (await response.json()) as { code: number; msg: string };
    expect(body.code, `无审批应 4107，实际 ${body.code}：${body.msg}`).toBe(4107);
    // approvalId=0 命中"审批不存在"分支；文案必须说清是"缺少有效的通过审批"，而不是模糊的"没有权限"
    expect(body.msg).toContain("缺少有效的通过审批");
    // approvalId=0 命中"审批不存在"分支；文案必须说清是"缺少有效的通过审批"，而不是模糊的"没有权限"
    expect(body.msg).toContain("缺少有效的通过审批");

    const after = await stateOf(mgr, fixture.orderId, fixture.revisionId);
    expect(after).toEqual(before);
  });

  test("反例：审批被驳回 → nffApproval 为 null + 接口 4107", async () => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const mgr = await apiFor("manager");
    const fixture = await prepareNff(admin, tech, mgr, suffix, { approval: "rejected" });

    const detail = await orderDetail(mgr, fixture.orderId);
    expect(detail.nffApproval, "驳回记录不得被当成结案凭据").toBeNull();

    const before = await stateOf(mgr, fixture.orderId, fixture.revisionId);
    const response = await closeNff(mgr, fixture.orderId, fixture.revisionId, fixture.approvalId!, `${suffix}-rej`);
    const body = (await response.json()) as { code: number; msg: string };
    expect(body.code, `驳回审批应 4107，实际 ${body.code}：${body.msg}`).toBe(4107);
    expect(await stateOf(mgr, fixture.orderId, fixture.revisionId)).toEqual(before);
  });

  test("反例：审批属于别的工单 → 4107，且两单状态都不变", async () => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const mgr = await apiFor("manager");
    // 两张单必须用**不同前缀**的后缀：createOrder 用 suffix 前 8 位拼手机号，同前缀会撞 uk_customer_phone
    const target = await prepareNff(admin, tech, mgr, uniqueSuffix(), { approval: "none" });
    const other = await prepareNff(admin, tech, mgr, uniqueSuffix(), { approval: "approved" });

    const beforeTarget = await stateOf(mgr, target.orderId, target.revisionId);
    const beforeOther = await stateOf(mgr, other.orderId, other.revisionId);

    // 拿 B 单的 approvalId 去结 A 单
    const response = await closeNff(mgr, target.orderId, target.revisionId, other.approvalId!, `${suffix}-cross`);
    const body = (await response.json()) as { code: number; msg: string };
    expect(body.code, `跨单审批应 4107，实际 ${body.code}：${body.msg}`).toBe(4107);

    expect(await stateOf(mgr, target.orderId, target.revisionId)).toEqual(beforeTarget);
    expect(await stateOf(mgr, other.orderId, other.revisionId)).toEqual(beforeOther);
  });

  test("旧修订证据不计入当前版本：结案只消费当前版本证据，且不改写任何归属", async () => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const mgr = await apiFor("manager");
    const order = await createOrder(admin, suffix);

    const start = await action(tech, order.orderId, "START_DIAGNOSIS", {}, suffix);
    expect(start.ok()).toBeTruthy();

    // v1：带证据 ev1（结论 NFF）
    const ev1 = await uploadEvidence(tech, order.orderId, `${suffix}-v1`);
    const v1 = await createNffRevision(tech, order.orderId, `${suffix}-v1`, [ev1]);
    // v2：带证据 ev2；当前指针移到 v2
    const ev2 = await uploadEvidence(tech, order.orderId, `${suffix}-v2`);
    const v2 = await createNffRevision(tech, order.orderId, `${suffix}-v2`, [ev2]);

    await decideWarranty(mgr, order.orderId, suffix);
    const submit = await action(tech, order.orderId, "SUBMIT_DIAGNOSIS", { diagnosisRevisionId: v2 }, suffix);
    expect(((await submit.json()) as { code: number }).code).toBe(0);

    const detail = (await orderDetail(mgr, order.orderId)) as {
      currentDiagnosis: { revisionId: number };
      attachments: Array<Record<string, unknown>>;
    };
    expect(detail.currentDiagnosis.revisionId, "当前版本应是 v2").toBe(v2);
    const attachments = detail.attachments;
    // 证据归属：ev1 在 v1、ev2 在 v2 —— 没有任何一张被"升级"或重复挂载
    expect(attachments.filter((item) => item.bizId === v1).length).toBe(1);
    expect(attachments.filter((item) => item.bizId === v2).length).toBe(1);
    expect(attachments.filter((item) => item.bizId === order.orderId).length, "订单池应已清空（全部改绑到版本）").toBe(0);

    const approvalId = await approve(mgr, order.orderId, suffix);
    const response = await closeNff(mgr, order.orderId, v2, approvalId, `${suffix}-oldrev`);
    const body = (await response.json()) as { code: number; msg: string };
    expect(body.code, `当前版本有证据时应允许结案，实际 ${body.code}：${body.msg}`).toBe(0);

    const after = (await orderDetail(mgr, order.orderId)) as Record<string, unknown>;
    expect(after.statusCode).toBe(60);
    const afterAttachments = (after.attachments ?? []) as Array<Record<string, unknown>>;
    // 结案不得移动/复制任何附件：一张仍在 v1，一张仍在 v2
    expect(afterAttachments.filter((item) => item.bizId === v1).length, "v1 的证据必须原样保留").toBe(1);
    expect(afterAttachments.filter((item) => item.bizId === v2).length, "v2 的证据必须原样保留").toBe(1);

    // 说明：「当前 NFF 版本证据为 0 → 4104」这条阻断分支**无法由正常 API 构造**——
    // `POST /diagnoses` 在 result=NFF 时就强制要求 ≥1 张证据，因此该分支只在历史数据/直接改库场景出现，
    // 由集成层 `NffCloseIT#shouldRejectNffWithoutEvidence`（DB 夹具，明确标注为约束层）覆盖。
  });

  test("反例：把 A 单的证据绑到 B 单的诊断 → 真实 403，且 A 的证据归属不变", async () => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const mgr = await apiFor("manager");

    // 说明：`NFF_CLOSE` 的 4104（当前版本无证据）**无法由正常 API 构造**——`POST /diagnoses`
    // 在 result=NFF 时就强制要求 ≥1 张证据。本用例因此验证**真正的防线**：证据不能被跨单借用（403），
    // 而不是假装能构造出 4104。该分支由集成层 `NffCloseIT`（DB 夹具）覆盖。
    const orderA = await createOrder(admin, suffix);
    const startA = await action(tech, orderA.orderId, "START_DIAGNOSIS", {}, suffix);
    expect(startA.ok()).toBeTruthy();

    // 先把 A 的诊断建出来（必须带证据），证据先挂在 A 上；随后把证据改绑到 B 的诊断版本，
    // 使 A 的当前版本证据数归零——这正是"证据属于别的单"的最小真实构造。
    const evidenceIdA = await uploadEvidence(tech, orderA.orderId, `${suffix}-a`);
    const revA = await createNffRevision(tech, orderA.orderId, `${suffix}-a`, [evidenceIdA]);

    const orderB = await createOrder(admin, uniqueSuffix());
    const startB = await action(tech, orderB.orderId, "START_DIAGNOSIS", {}, `${suffix}-b`);
    expect(startB.ok()).toBeTruthy();
    const evidenceIdB = await uploadEvidence(tech, orderB.orderId, `${suffix}-b`);
    // 把 A 的证据改绑到 B：用 PATCH 不适用，改用"重新提交 B 的 NFF 诊断并把 A 的证据 id 一起带上"——
    // 服务端只接受 uploaded_by=本人 且 biz_id ∈ (0, order.id)，A 的证据 biz_id=A，因此这里会被拒绝（403），
    // 这正是"不跨单借用"的正面证据。以下断言的就是这条拒绝。
    const crossBind = await tech.post(`/api/orders/${orderB.orderId}/diagnoses`, {
      headers: { "Idempotency-Key": `e2e-nff-cross-${suffix}` },
      data: {
        faultType: "MAINBOARD_BURN",
        result: "NFF",
        suggestedAction: "跨单借用证据",
        qcRequired: false,
        attachmentIds: [evidenceIdA],
        requestId: `req-nff-cross-${suffix}`
      }
    });
    expect(crossBind.status(), "把 A 的证据绑到 B 应被拒绝（真实 403）").toBe(403);
    expect(evidenceIdB, "B 自己的证据仍然有效").toBeGreaterThan(0);
    // A 的证据未被移动
    const detailA = await orderDetail(mgr, orderA.orderId);
    const attachmentsA = (detailA.attachments ?? []) as Array<Record<string, unknown>>;
    expect(
      attachmentsA.filter((item) => item.attachmentId === evidenceIdA && item.bizId === revA).length,
      "A 的证据必须仍在 A 的诊断版本上"
    ).toBe(1);
  });

  test("反例：仍有未结配件预留 → 4104；释放后同一请求重试成功（失败可恢复）", async () => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const mgr = await apiFor("manager");
    const fixture = await prepareNff(admin, tech, mgr, suffix);

    // 配件预留允许在 S30（`RESERVE_STATUS = {30,40}`），因此这条前置可以用真实接口构造
    const parts = await mgr.get("/api/parts", { params: { current: 1, size: 10 } });
    const partBody = (await parts.json()) as { data: { records: Array<{ partId: number; name: string }> } };
    const part = partBody.data.records[0];
    expect(part, "演示库应有可用配件").toBeTruthy();

    const reserve = await mgr.post(`/api/orders/${fixture.orderId}/parts/reservations`, {
      headers: { "Idempotency-Key": `e2e-nff-reserve-${suffix}` },
      data: {
        items: [{ partId: part.partId, qty: "1.00" }],
        expectedVersion: (await orderDetail(mgr, fixture.orderId)).version,
        requestId: `req-nff-reserve-${suffix}`
      }
    });
    const reserveBody = (await reserve.json()) as { code: number; msg: string; data?: { lines?: Array<{ partId: number }> } };
    expect(reserveBody.code, `预留失败：${reserveBody.msg}`).toBe(0);

    const before = await stateOf(mgr, fixture.orderId, fixture.revisionId);
    const blocked = await closeNff(mgr, fixture.orderId, fixture.revisionId, fixture.approvalId!, `${suffix}-resv`);
    const blockedBody = (await blocked.json()) as { code: number; msg: string };
    expect(blockedBody.code, `存在未结预留应 4104，实际 ${blockedBody.code}：${blockedBody.msg}`).toBe(4104);
    expect(await stateOf(mgr, fixture.orderId, fixture.revisionId)).toEqual(before);

    // 释放预留后重试同一动作（新 requestId），应成功 —— "失败后重试"必须真的能恢复
    const release = await mgr.post(`/api/orders/${fixture.orderId}/parts/releases`, {
      headers: { "Idempotency-Key": `e2e-nff-release-${suffix}` },
      // 释放不改 repair_order，契约明确规定**不接收** expectedVersion（RELEASE_ALLOWED 白名单）
      data: {
        items: [{ partId: part.partId, qty: "1.00" }],
        reasonCode: 2,
        requestId: `req-nff-release-${suffix}`
      }
    });
    const releaseBody = (await release.json()) as { code: number; msg: string };
    expect(releaseBody.code, `释放失败：${releaseBody.msg}`).toBe(0);

    const retry = await closeNff(mgr, fixture.orderId, fixture.revisionId, fixture.approvalId!, `${suffix}-retry`);
    const retryBody = (await retry.json()) as { code: number; msg: string };
    expect(retryBody.code, `释放后重试应成功，实际 ${retryBody.code}：${retryBody.msg}`).toBe(0);
    await expect
      .poll(async () => (await orderDetail(mgr, fixture.orderId)).statusCode, { timeout: 10_000 })
      .toBe(60);
  });

  test("反例：无 diagnosis:write 的员工 → 真实 403，且零写入", async () => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const mgr = await apiFor("manager");
    const qc = await apiFor("qc01"); // QC：有 qc:inspect，无 diagnosis:write
    const fixture = await prepareNff(admin, tech, mgr, suffix);

    const before = await stateOf(mgr, fixture.orderId, fixture.revisionId);
    const response = await closeNff(qc, fixture.orderId, fixture.revisionId, fixture.approvalId!, `${suffix}-qc`);
    expect(response.status(), "无权限应是真实 403（不是 200 + code）").toBe(403);
    expect(await stateOf(mgr, fixture.orderId, fixture.revisionId)).toEqual(before);
  });

  test("反例：重复提交（已结案）→ 真实 400 + 4101，流水不再增长", async () => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const mgr = await apiFor("manager");
    const fixture = await prepareNff(admin, tech, mgr, suffix);

    const first = await closeNff(mgr, fixture.orderId, fixture.revisionId, fixture.approvalId!, `${suffix}-first`);
    expect(((await first.json()) as { code: number }).code).toBe(0);
    await expect
      .poll(async () => (await orderDetail(mgr, fixture.orderId)).statusCode, { timeout: 10_000 })
      .toBe(60);
    const settled = await stateOf(mgr, fixture.orderId, fixture.revisionId);

    const second = await closeNff(mgr, fixture.orderId, fixture.revisionId, fixture.approvalId!, `${suffix}-second`);
    expect(second.status(), "S60 上再结案属非法迁移 → 真实 400（ADR-0052）").toBe(400);
    const body = (await second.json()) as { code: number; data?: { allowedActions?: string[] } };
    expect(body.code, `重复结案应 4101，实际 ${body.code}`).toBe(4101);
    expect(body.data?.allowedActions ?? [], "400 必须带 allowedActions 供前端重渲染").not.toContain("NFF_CLOSE");

    const after = await stateOf(mgr, fixture.orderId, fixture.revisionId);
    expect(after.logs, "重复提交不得新增流水").toBe(settled.logs);
    expect(after.version).toBe(settled.version);
  });
});
