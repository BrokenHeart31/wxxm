import { test, expect, type APIRequestContext, type Page } from "@playwright/test";
import { advanceToRepairing, apiContext, createOrder, login, uniqueSuffix } from "./support";

/**
 * 配件台账写操作 E2E（`T-P302` / `T-P210`）。
 *
 * <p>**为什么必须看库存数字**：四条动作的语义差别只在"动哪一列"——预留只动 `reserved`、
 * 消耗同时动 `on_hand` 与 `reserved`、退回只动 `on_hand`、释放只动 `reserved`。
 * 界面四个按钮长得很像，接错端点会静默虚增/虚减库存且不报错。
 *
 * <p>**测试自清理**（重要）：配件库存是**共享状态**（演示数据只有 3 个件）。
 * 每条用例结束前必须把库存恢复到进入时的值，否则跑几次之后演示数据就再也 reset 不回来
 * （`clean-demo.sql` 的库存复原只在"仍是演示终态"时生效，这是它的防误覆盖设计）：
 * <ul>
 *   <li>预留 → 用「释放」抵消（只动 reserved）；</li>
 *   <li>消耗 → 用「退回」抵消（消耗减 on_hand，退回加回 on_hand）。</li>
 * </ul>
 */
async function stock(api: APIRequestContext, partId: number): Promise<{ onHand: number; reserved: number }> {
  const response = await api.get(`/api/parts/${partId}/stock`);
  const body = (await response.json()) as {
    code: number;
    data: { qtyOnHand: string; qtyReserved: string };
  };
  expect(body.code, "读库存业务码").toBe(0);
  return { onHand: Number(body.data.qtyOnHand), reserved: Number(body.data.qtyReserved) };
}

/** 走 API 做补偿（不经页面，避免"补偿"动作干扰被测断言）。 */
async function apiMove(
  api: APIRequestContext,
  orderId: number,
  kind: "releases" | "returns",
  partId: number,
  qty: string,
  suffix: string
): Promise<void> {
  const response = await api.post(`/api/orders/${orderId}/parts/${kind}`, {
    headers: { "Idempotency-Key": `e2e-clean-${kind}-${suffix}` },
    data: { items: [{ partId, qty }], reasonCode: 3, requestId: `req-cl-${suffix.slice(-8)}` }
  });
  const body = (await response.json()) as { code: number; msg: string };
  expect(body.code, `补偿动作 ${kind} 应成功：${body.msg}`).toBe(0);
}

async function chooseCandidate(page: Page): Promise<number> {
  const select = page.locator("#pm-part");
  const value = await select.locator("option:not([disabled])").nth(1).getAttribute("value");
  await select.selectOption(String(value));
  return Number(value);
}

async function chooseExisting(page: Page, partId: number): Promise<void> {
  await page.locator("#pm-source").selectOption("ledger");
  await page.locator("#pm-part").selectOption(String(partId));
}

test.describe("配件台账写操作", () => {
  test("预留只增预留、释放只减预留，抵消后库存回到原值", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToRepairing(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    await expect(page.locator(".parts-form")).toBeVisible();

    const partId = await chooseCandidate(page);
    expect(partId, "目录应有可用配件").toBeGreaterThan(0);
    const before = await stock(api, partId);
    expect(before.reserved, "起点不应有未结预留").toBe(0);
    expect(before.onHand, "起点应有足够在手量").toBeGreaterThanOrEqual(1);

    await page.locator("#pm-qty").fill("1.00");
    await page.getByRole("button", { name: "预留" }).click();
    await expect(page.locator(".result")).toContainText("已预留", { timeout: 15_000 });

    const afterReserve = await stock(api, partId);
    expect(afterReserve.reserved, "预留后 reserved +1").toBe(before.reserved + 1);
    expect(afterReserve.onHand, "预留不得改变在手").toBe(before.onHand);

    await chooseExisting(page, partId);
    await page.getByRole("button", { name: "释放" }).click();
    await expect(page.locator(".result")).toContainText("已释放", { timeout: 15_000 });

    const afterRelease = await stock(api, partId);
    expect(afterRelease.reserved, "释放后 reserved 回到原值").toBe(before.reserved);
    expect(afterRelease.onHand, "释放绝不能改变在手（否则就是虚增库存）").toBe(before.onHand);
  });

  test("提交中按钮被禁用，连点不会产生两次预留", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToRepairing(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    await expect(page.locator(".parts-form")).toBeVisible();
    const partId = await chooseCandidate(page);
    const before = await stock(api, partId);
    await page.locator("#pm-qty").fill("1.00");

    // 人为延迟响应，制造确定的"提交中"窗口（不靠两次真实点击的竞速）
    await page.route("**/api/orders/*/parts/reservations", async (route) => {
      await new Promise((resolve) => setTimeout(resolve, 800));
      await route.continue();
    });
    const reserveButton = page.getByRole("button", { name: "预留" });
    await reserveButton.click();
    await expect(reserveButton, "提交中应进入 disabled").toBeDisabled();
    await reserveButton.click({ force: true }).catch(() => undefined);
    await expect(page.locator(".result")).toContainText("已预留", { timeout: 15_000 });
    await page.unroute("**/api/orders/*/parts/reservations");

    const after = await stock(api, partId);
    expect(after.reserved, "连点只应产生 1 次预留").toBe(before.reserved + 1);

    await apiMove(api, order.orderId, "releases", partId, "1.00", suffix);
    expect((await stock(api, partId)).reserved).toBe(before.reserved);
  });

  test("库存不足 -> 服务端拒绝并原样提示，库存不变", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToRepairing(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    await expect(page.locator(".parts-form")).toBeVisible();
    const partId = await chooseCandidate(page);
    const before = await stock(api, partId);

    await page.locator("#pm-qty").fill("9999.00");
    await page.getByRole("button", { name: "预留" }).click();

    const alert = page.getByRole("alert");
    await expect(alert).toBeVisible({ timeout: 15_000 });
    await expect(alert).toContainText(/库存不足|可用量不足|预留失败/);

    const after = await stock(api, partId);
    expect(after.reserved).toBe(before.reserved);
    expect(after.onHand).toBe(before.onHand);
  });

  test("消耗同时减在手与预留，退回补回在手（净效果复原）", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToRepairing(api, order, suffix);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    await expect(page.locator(".parts-form")).toBeVisible();
    const partId = await chooseCandidate(page);
    const before = await stock(api, partId);

    const reserve = await api.post(`/api/orders/${order.orderId}/parts/reservations`, {
      headers: { "Idempotency-Key": `e2e-cc-${suffix}` },
      data: { items: [{ partId, qty: "1.00" }], requestId: `req-cc-${suffix.slice(-8)}` }
    });
    expect(((await reserve.json()) as { code: number }).code, "前置预留应成功").toBe(0);

    await page.locator("#pm-qty").fill("1.00");
    await chooseExisting(page, partId);
    await page.getByRole("button", { name: "消耗" }).click();
    await expect(page.locator(".result")).toContainText("已消耗", { timeout: 15_000 });

    const afterConsume = await stock(api, partId);
    expect(afterConsume.onHand, "消耗应在手 -1").toBe(before.onHand - 1);
    expect(afterConsume.reserved, "消耗应预留 -1").toBe(before.reserved);

    // 自清理：退回把在手加回来，净效果回到起点
    await apiMove(api, order.orderId, "returns", partId, "1.00", suffix);
    const restored = await stock(api, partId);
    expect(restored.onHand, "退回后在手应复原").toBe(before.onHand);
    expect(restored.reserved).toBe(before.reserved);
  });
});
