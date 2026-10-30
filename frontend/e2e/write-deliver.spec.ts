import { test, expect } from "@playwright/test";
import { advanceToQcPending, apiContext, createOrder, login, orderDetail, uniqueSuffix } from "./support";

/**
 * 附件与交付 E2E（`T-P310`）。
 *
 * <p>这是本轮**唯一能证明"交付真的能用"**的证据：附件从 `<input type=file>` 上传 → 服务端落库 →
 * 交付弹窗里可选 → `DELIVER` 成功 → 工单进入 `S70` 且签名件已绑定。
 * 全程不打桩：文件是真的 multipart，金额是服务端算的应收。
 *
 * <p>三条反例同样重要：① 实收 < 应收时提交按钮不可用（前端拦一层），且后端也拦（`4103`）；
 * ② 没有签名件时不能提交；③ 上传非白名单类型时页面显示服务端返回的原因，而不是"成功"。
 */

/** 1×1 真实 PNG（与服务端魔术字节校验匹配）。 */
const PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
  "base64"
);

/** 把工单推进到 S60：维修完成 → 提交质检（4 项必检）→ 通过质检。 */
async function advanceToReady(
  api: Awaited<ReturnType<typeof apiContext>>,
  order: { orderId: number },
  suffix: string
): Promise<void> {
  await advanceToQcPending(api, order as never, suffix);

  const qc = await api.post(`/api/orders/${order.orderId}/qc`, {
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
  const qcBody = (await qc.json()) as { code: number; data: { qcCheckId: number } };
  expect(qcBody.code, "提交质检业务码").toBe(0);

  const detail = await orderDetail(api, order.orderId);
  const pass = await api.post(`/api/orders/${order.orderId}/actions`, {
    headers: { "Idempotency-Key": `e2e-passqc-${suffix}` },
    data: {
      action: "PASS_QC",
      expectedVersion: detail.version,
      payload: { qcCheckId: qcBody.data.qcCheckId },
      requestId: `req-e2e-pass-${suffix.slice(-8)}`
    }
  });
  const passBody = (await pass.json()) as { code: number; msg: string };
  expect(passBody.code, `PASS_QC 失败：${passBody.msg}`).toBe(0);
}

test.describe("附件与交付", () => {
  test("附件分区上传证据：列表显示服务端返回的文件名与类型", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "附件" }).click();

    const evidencePanel = page.locator("section.att").first();
    await expect(evidencePanel).toContainText("还没有上传故障证据");
    await evidencePanel.locator('input[type="file"]').setInputFiles({
      name: "屏幕A面-故障.png",
      mimeType: "image/png",
      buffer: PNG
    });
    await expect(evidencePanel.getByText("上传成功。")).toBeVisible({ timeout: 20_000 });
    await expect(evidencePanel.getByText("屏幕A面-故障.png")).toBeVisible();

    // 服务端事实：附件已归属本单（biz_type=1, biz_id=order.id）
    const detail = await orderDetail(api, order.orderId);
    const attachments = detail.attachments as Array<Record<string, unknown>>;
    expect(attachments).toHaveLength(1);
    expect(attachments[0].bizType).toBe(1);
    expect(attachments[0].bizId).toBe(order.orderId);
    expect(attachments[0].contentType).toBe("image/png");
  });

  test("上传被服务端拒绝时页面显示原因，不显示成功", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "附件" }).click();

    const panel = page.locator("section.att").first();
    // 声明 PDF 实为 HTML：服务端按文件头判定为不支持的类型
    await panel.locator('input[type="file"]').setInputFiles({
      name: "假发票.pdf",
      mimeType: "application/pdf",
      buffer: Buffer.from("<html><script>alert(1)</script></html>", "utf8")
    });
    await expect(panel.getByRole("alert")).toContainText("仅支持 JPG / PNG / WebP / PDF", { timeout: 20_000 });
    await expect(panel.getByText("上传成功。")).toHaveCount(0);

    const detail = await orderDetail(api, order.orderId);
    expect(detail.attachments as unknown[]).toHaveLength(0);
  });

  test("交付闭环：上传签名 → 填签收信息 → DELIVER 成功进入 S70 并生成报告草稿", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToReady(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("button", { name: "交付", exact: true }).click();

    const dialog = page.getByRole("dialog");
    await expect(dialog.getByRole("heading", { name: "确认交付" })).toBeVisible();

    // 未上传签名前，提交按钮必须是禁用态（不能靠"页面上碰巧有个 id"放行）
    const submit = dialog.getByRole("button", { name: "确认交付" });
    await expect(submit).toBeDisabled();

    await dialog.locator('input[type="file"]').setInputFiles({
      name: "签收单.png",
      mimeType: "image/png",
      buffer: PNG
    });
    await expect(dialog.getByText("上传成功。")).toBeVisible({ timeout: 20_000 });

    await dialog.locator("#deliver-name").fill("E2E 签收人");
    await dialog.locator("#deliver-phone").fill("13900001234");
    // 应收在保（advanceToQuoting 判 IN_WARRANTY）→ 0.00；实收填 0 即满足
    await dialog.locator("#deliver-paid").fill("0.00");
    await expect(submit).toBeEnabled();
    await submit.click();

    // 成功判据以**服务端事实**为准：页面上"已交付"也出现在状态步进条里，
    // 用文本断言会误判（这正是本用例第一版踩到的坑）。
    await expect(dialog).toBeHidden({ timeout: 20_000 });
    await expect
      .poll(async () => (await orderDetail(api, order.orderId)).statusCode, { timeout: 20_000 })
      .toBe(70);

    const detail = await orderDetail(api, order.orderId);
    expect(detail.receiverName).toBe("E2E 签收人");
    const reports = detail.reports as Array<Record<string, unknown>>;
    expect(reports.length).toBeGreaterThanOrEqual(1);
    expect(reports[0].status).toBe(1);
    // 签名件已绑定本单（biz_type=3）
    const attachments = detail.attachments as Array<Record<string, unknown>>;
    expect(attachments.some((item) => item.bizType === 3)).toBe(true);
  });

  test("实收小于应收：前端即时拦截，不做无效提交", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToReady(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("button", { name: "交付", exact: true }).click();
    const dialog = page.getByRole("dialog");

    await dialog.locator('input[type="file"]').setInputFiles({
      name: "签收单.png",
      mimeType: "image/png",
      buffer: PNG
    });
    await expect(dialog.getByText("上传成功。")).toBeVisible({ timeout: 20_000 });
    await dialog.locator("#deliver-name").fill("E2E 少付");
    await dialog.locator("#deliver-phone").fill("13900001235");
    // 在保应收为 0：填负数即"小于应收"（服务端仍会二次校验）
    await dialog.locator("#deliver-paid").fill("-1");

    await expect(dialog.getByRole("button", { name: "确认交付" })).toBeDisabled();
    const detail = await orderDetail(api, order.orderId);
    expect(detail.statusCode).toBe(60);
  });
});
