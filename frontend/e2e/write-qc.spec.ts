import { test, expect } from "@playwright/test";
import { advanceToQcPending, apiContext, createOrder, login, orderDetail, uniqueSuffix } from "./support";

/**
 * 质检记录与操作 E2E（`T-P302`）。
 *
 * <p>要点：① 必检 4 项由**服务端派生结论**，页面不提供"整单合格"开关；② `FAIL` 必须写原因；
 * ③ 退回只在"最新轮次不合格"时出现 —— 没有轮次却能退回，等于跳过质检。
 */
test.describe("质检记录与操作", () => {
  test("提交全项合格：轮次 1 通过，页面显示轮次与结论", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToQcPending(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "质检与交付", exact: true }).click();
    await page.getByRole("button", { name: "提交质检轮次" }).click();
    await expect(page.locator(".qc-table")).toBeVisible();

    // 默认全 PASS，直接提交
    await page.getByRole("button", { name: "提交本轮质检" }).click();
    await expect(page.locator(".qc-panel")).toContainText("最新第 1 轮：通过", { timeout: 15_000 });

    const detail = await orderDetail(api, order.orderId);
    const rounds = detail.qcRounds as Array<Record<string, unknown>>;
    expect(rounds).toHaveLength(1);
    expect(rounds[0].roundNo).toBe(1);
    expect(rounds[0].result).toBe(1);
  });

  test("质检通过：PASS_QC 后工单进入 S60", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToQcPending(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "质检与交付", exact: true }).click();
    await page.getByRole("button", { name: "提交质检轮次" }).click();
    await page.getByRole("button", { name: "提交本轮质检" }).click();
    await expect(page.locator(".qc-panel")).toContainText("最新第 1 轮：通过", { timeout: 15_000 });

    const passButton = page.getByRole("button", { name: "质检通过（放行）" });
    await expect(passButton).toBeVisible({ timeout: 15_000 });
    await passButton.click();
    await page.getByRole("button", { name: "确认通过" }).click();

    await expect.poll(async () => (await orderDetail(api, order.orderId)).statusCode).toBe(60);
  });

  test("不合格必须写原因；退回后工单回 S40 且轮次保留", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToQcPending(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "质检与交付", exact: true }).click();
    await page.getByRole("button", { name: "提交质检轮次" }).click();

    // 功能项判不合格，但不写原因 -> 前端必须拦住
    await page.getByLabel("功能结论").selectOption("FAIL");
    await page.getByRole("button", { name: "提交本轮质检" }).click();
    await expect(page.getByRole("alert")).toContainText("必须填写原因");
    expect(((await orderDetail(api, order.orderId)).qcRounds as unknown[]).length).toBe(0);

    await page.getByLabel("功能原因").fill("E2E：充电仍无反应");
    await page.getByRole("button", { name: "提交本轮质检" }).click();
    await expect(page.locator(".qc-panel")).toContainText("最新第 1 轮：不通过", { timeout: 15_000 });

    const detail = await orderDetail(api, order.orderId);
    const rounds = detail.qcRounds as Array<Record<string, unknown>>;
    expect(rounds).toHaveLength(1);
    expect(rounds[0].result).toBe(2);

    const qcActions = page.getByRole("region", { name: "质检记录与操作", exact: true });
    const returnButton = qcActions.getByRole("button", { name: "退回维修", exact: true });
    await expect(returnButton).toBeVisible();
    await returnButton.click();
    await page.locator("#qc-return-reason").fill("E2E：功能项不合格，返修后重检");
    await page.getByRole("button", { name: "确认退回" }).click();

    await expect.poll(async () => (await orderDetail(api, order.orderId)).statusCode).toBe(40);
    // 退回不改写已提交轮次（历史是事实）
    const after = await orderDetail(api, order.orderId);
    expect((after.qcRounds as Array<Record<string, unknown>>)[0].result).toBe(2);
  });

  test("没有质检轮次时不出现\"退回维修\"（界面不提供会必失败的动作）", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToQcPending(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "质检与交付", exact: true }).click();
    await expect(page.getByRole("button", { name: "提交质检轮次" })).toBeVisible();
    await expect(page.getByRole("button", { name: "退回维修" })).toHaveCount(0);
    // 详情里也没有轮次
    expect(((await orderDetail(api, order.orderId)).qcRounds as unknown[]).length).toBe(0);
  });
});
