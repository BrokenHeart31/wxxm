import { expect, test } from "@playwright/test";
import { apiFor, createOrder, loginAs, orderDetail, uniqueSuffix } from "./support";

test.use({ reducedMotion: "reduce" });

const png = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jWZsAAAAASUVORK5CYII=", "base64");

test("管理员在工单内完成裁决，技师提交诊断并复开回读", async ({ browser, page, baseURL }, testInfo) => {
  const intake = await apiFor("cs01");
  const staff = await apiFor("admin");
  const order = await createOrder(intake, uniqueSuffix());
  const url = `/orders/${order.orderId}`;
  const reason = "已核对购机记录、序列号和保修计划，确认设备具备保修资格。";
  const technician = await browser.newPage({ baseURL, reducedMotion: "reduce" });

  try {
    await loginAs(technician, "tech01");
    await technician.goto(url);
    await technician.getByRole("button", { name: "开始检测", exact: true }).click();
    await technician.getByRole("dialog").getByRole("button", { name: "执行", exact: true }).click();
    await expect.poll(async () => (await orderDetail(staff, order.orderId)).statusCode).toBe(20);
    const prerequisite = technician.getByRole("button", { name: "查看保修前置", exact: true });
    await prerequisite.click();
    await expect(technician.getByText("当前账号无保修裁决权限", { exact: false })).toBeVisible();
    await expect(technician.getByRole("button", { name: "保存保修裁决", exact: true })).toHaveCount(0);

    await loginAs(page, "admin");
    await page.goto(url);
    await page.getByRole("button", { name: "评估保修资格", exact: true }).click();
    await page.getByRole("combobox", { name: "人工裁决", exact: true }).selectOption("IN_WARRANTY");
    await page.getByRole("textbox", { name: "裁决理由", exact: true }).fill(reason);
    const other = await createOrder(intake, uniqueSuffix());
    const foreign = await staff.post("/api/attachments", {
      multipart: { bizType: "6", bizId: String(other.orderId), file: { name: "其他工单.png", mimeType: "image/png", buffer: png } }
    });
    expect(foreign.ok()).toBeTruthy();
    const { data: foreignFile } = await foreign.json();
    const rejected = await staff.post(`/api${url}/warranty-decisions`, {
      headers: { "Idempotency-Key": `evidence-${order.orderId}` },
      data: {
        decision: "IN_WARRANTY", reason, expectedVersion: (await orderDetail(staff, order.orderId)).version,
        requestId: `evidence-${order.orderId}`, evidenceAttachmentIds: [foreignFile.attachmentId]
      }
    });
    expect(rejected.status()).toBe(403);
    await page.getByText("保修证据（可选）", { exact: true }).click();
    const upload = page.waitForResponse(response => response.url().endsWith("/api/attachments") && response.request().method() === "POST");
    await page.getByLabel("选择要上传的附件（上传保修证据）").setInputFiles({
      name: "购机凭证.png", mimeType: "image/png", buffer: png
    });
    const { data: file } = await (await upload).json();
    await expect(page.getByRole("checkbox", { name: "购机凭证.png" })).toBeChecked();
    await page.getByRole("button", { name: "保存保修裁决", exact: true }).click();
    await expect.poll(async () => (await orderDetail(staff, order.orderId)).warrantyStatus).toBe(1);

    await page.reload();
    const history = page.waitForResponse((response) => {
      const request = new URL(response.url());
      return request.pathname === `/api${url}/timeline` && request.searchParams.get("action") === "WARRANTY_DECISION";
    });
    await page.getByText("裁决记录", { exact: true }).click();
    const timeline = await (await history).json();
    expect(timeline.code).toBe(0);
    expect(timeline.data.records).toHaveLength(1);
    expect(timeline.data.records[0]).toMatchObject({
      reason, warrantyChange: { from: 0, to: 1, evidenceAttachmentIds: [file.attachmentId] }
    });
    const evidenceInHistory = page.locator(".warranty__history").getByText("购机凭证.png", { exact: true });
    await expect(evidenceInHistory).toBeVisible();
    const download = page.waitForEvent("download");
    await page.locator(".warranty__history").getByRole("button", { name: "下载", exact: false }).click();
    expect((await download).suggestedFilename()).toBe("购机凭证.png");
    await page.screenshot({ path: testInfo.outputPath("admin-warranty-decision.png") });

    await technician.reload();
    await technician.getByRole("tab", { name: "诊断与维修", exact: true }).click();
    await technician.locator("#dx-fault").fill("显示异常");
    await technician.locator("#dx-symptom").fill("屏幕亮度间歇异常。");
    await technician.locator("#dx-action").fill("复检显示组件连接并记录亮度结果。");
    await technician.getByRole("button", { name: "正式提交诊断", exact: true }).click();
    await expect.poll(async () => (await orderDetail(staff, order.orderId)).currentDiagnosis).toMatchObject({
      revisionNo: 1,
      symptom: "屏幕亮度间歇异常。"
    });
    await technician.getByRole("button", { name: "提交诊断", exact: true }).click();
    await technician.getByRole("dialog").getByRole("button", { name: "执行", exact: true }).click();
    await expect.poll(async () => (await orderDetail(staff, order.orderId)).statusCode).toBe(30);
    await page.reload();
    await expect(page.getByText("屏幕亮度间歇异常。", { exact: true })).toBeVisible();
    await page.screenshot({ path: testInfo.outputPath("diagnosis-reopened.png") });
  } finally {
    await technician.close();
    await intake.dispose();
    await staff.dispose();
  }
});
