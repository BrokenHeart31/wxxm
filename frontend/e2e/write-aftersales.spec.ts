import { test, expect } from "@playwright/test";
import { advanceToCancelled, apiContext, createOrder, listCases, login, uniqueSuffix } from "./support";

/**
 * 售后事件写操作 E2E（`T-P302` / `T-P211`）。
 *
 * <p>验收三条业务边界：
 * <ol>
 *   <li>**原单不被改**：开事件、流转全过程原单状态不变（`A-I1`）——这是售后模块最容易被写错的地方；</li>
 *   <li>**活跃唯一**：同单同类型只能有一条活跃事件，第二次被拒绝且界面有明确提示；</li>
 *   <li>**界面不提供非法动作**：`OPEN` 上没有"关闭"，已关闭的事件没有动作按钮。</li>
 * </ol>
 */
test.describe("售后事件写操作", () => {
  test("创建投诉事件：落库为 OPEN，原单状态不变", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToCancelled(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "售后" }).click();
    await page.getByRole("button", { name: "新建售后事件" }).click();
    await expect(page.locator(".as-form")).toBeVisible();

    await page.locator("#as-type").selectOption("COMPLAINT");
    await page.locator("#as-reason").fill("E2E：客户投诉取机等待时间过长");
    await page.getByRole("button", { name: "创建事件" }).click();

    await expect(page.getByText(/已创建/).first()).toBeVisible({ timeout: 15_000 });
    await expect(page.locator(".as-item")).toHaveCount(1);
    await expect(page.locator(".as-item")).toContainText("投诉");
    await expect(page.locator(".as-item")).toContainText("待处理");

    const cases = await listCases(api, order.orderId);
    expect(cases).toHaveLength(1);
    expect(cases[0].status).toBe("OPEN");
    expect(cases[0].isActive).toBe(true);

    await page.reload({ waitUntil: "domcontentloaded" });
    await page.getByRole("tab", { name: "售后", exact: true }).click();
    await expect(page.locator(".as-item")).toHaveCount(1);
    await expect(page.locator(".as-item")).toContainText("E2E：客户投诉取机等待时间过长");

    // A-I1：原单状态不被售后事件改变
    const detail = await api.get(`/api/orders/${order.orderId}`);
    expect(((await detail.json()) as { data: { statusCode: number } }).data.statusCode).toBe(80);
  });

  test("合法流转：受理后变处理中，界面按钮随状态变化", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToCancelled(api, order, suffix);

    const created = await api.post("/api/after-sales-cases", {
      headers: { "Idempotency-Key": `e2e-case-${suffix}` },
      data: { orderId: order.orderId, type: "COMPLAINT", reason: "E2E：流程流转用事件", requestId: `req-cs-${suffix.slice(-8)}` }
    });
    expect(((await created.json()) as { code: number }).code, "前置建事件应成功").toBe(0);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "售后" }).click();
    await expect(page.locator(".as-item")).toHaveCount(1);

    // OPEN：有"受理"，没有"关闭"
    await expect(page.getByRole("button", { name: "受理", exact: true })).toBeVisible();
    await expect(page.getByRole("button", { name: "关闭", exact: true })).toHaveCount(0);

    await page.getByRole("button", { name: "受理", exact: true }).click();
    await page.getByRole("button", { name: "确认", exact: true }).click();
    await expect(page.locator(".as-item")).toContainText("处理中", { timeout: 15_000 });

    const cases = await listCases(api, order.orderId);
    expect(cases[0].status).toBe("PROCESSING");
  });

  test("同单同类型重复创建被拒绝，界面提示且库内仍只有 1 条", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToCancelled(api, order, suffix);

    const first = await api.post("/api/after-sales-cases", {
      headers: { "Idempotency-Key": `e2e-case1-${suffix}` },
      data: { orderId: order.orderId, type: "COMPLAINT", reason: "E2E：第一条投诉", requestId: `req-c1-${suffix.slice(-8)}` }
    });
    expect(((await first.json()) as { code: number }).code).toBe(0);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "售后" }).click();
    await page.getByRole("button", { name: "新建售后事件" }).click();
    await page.locator("#as-type").selectOption("COMPLAINT");
    await page.locator("#as-reason").fill("E2E：重复投诉");
    await page.getByRole("button", { name: "创建事件" }).click();

    const alert = page.getByRole("alert");
    await expect(alert).toBeVisible({ timeout: 15_000 });
    await expect(alert).toContainText(/活跃售后事件|已存在/);

    expect(await listCases(api, order.orderId)).toHaveLength(1);
    await expect(page.locator(".as-item")).toHaveCount(1);
  });

  test("关闭事件必须填结论；关闭后不再提供任何动作", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToCancelled(api, order, suffix);

    const created = await api.post("/api/after-sales-cases", {
      headers: { "Idempotency-Key": `e2e-case2-${suffix}` },
      data: { orderId: order.orderId, type: "DISPUTE", reason: "E2E：质保争议", requestId: `req-c2-${suffix.slice(-8)}` }
    });
    expect(((await created.json()) as { code: number }).code).toBe(0);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "售后" }).click();
    // DISPUTE 在 OPEN 时只有"受理/拒绝"，先受理到 PROCESSING 才有"关闭"
    await page.getByRole("button", { name: "受理", exact: true }).click();
    await page.getByRole("button", { name: "确认", exact: true }).click();
    await expect(page.locator(".as-item")).toContainText("处理中", { timeout: 15_000 });

    await page.getByRole("button", { name: "关闭", exact: true }).click();
    // 不填结论直接确认 -> 前端拦住
    await page.getByRole("button", { name: "确认关闭" }).click();
    await expect(page.getByRole("alert")).toContainText("关闭必须填写结论");

    await page.locator("#as-close").fill("E2E：已与客户确认属人为损坏，按保外处理");
    await page.getByRole("button", { name: "确认关闭" }).click();
    await expect(page.locator(".as-item")).toContainText("已关闭", { timeout: 15_000 });

    // 已关闭事件不再提供任何动作按钮
    await expect(page.locator(".as-actions")).toHaveCount(0);
    const cases = await listCases(api, order.orderId);
    expect(cases[0].status).toBe("CLOSED");
    expect(cases[0].isActive).toBe(false);
  });
});
