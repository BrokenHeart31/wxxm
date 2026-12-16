import { test, expect } from "@playwright/test";
import {
  advanceToQuoting,
  apiContext,
  createOrder,
  listQuotes,
  login,
  orderDetail,
  uniqueSuffix
} from "./support";

/**
 * 报价写操作 E2E（`T-P302` 验收 / `T-P303` 第三项）。
 *
 * <p>每条用例都做到"四件事"：**真请求**（断言 HTTP 与业务码）、**页面状态变化**、
 * **重读数据仍成立**（服务端为权威）、**重复/非法操作不留脏数据**。
 *
 * <p>本文件同时是 `R47`（前端金额预览）的验证点：无折扣场景下前端预览必须与服务端复算**完全一致**；
 * 服务端返回的 `amountGross` 是最终事实，页面不得自算一个不同的数。
 */
test.describe("报价写操作", () => {
  test("新建草稿：前端预览与服务端复算一致，且重读仍是草稿", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToQuoting(api, order, suffix);

    const quotePosts: string[] = [];
    page.on("request", (request) => {
      if (request.method() === "POST" && request.url().includes("/quotes")) {
        quotePosts.push(request.url());
      }
    });

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    await page.getByRole("button", { name: /新建报价|修改草稿|重新报价/ }).first().click();
    await expect(page.locator(".draft-form")).toBeVisible();

    await page.locator("#q-name-0").fill("更换电源键组件");
    await page.locator("#q-price-0").fill("120.00");
    await page.locator("#q-qty-0").fill("1.00");
    await page.locator("#q-tax").fill("0.13");

    // 前端预览（净额/税额/总额）
    await expect(page.locator(".totals")).toContainText("120.00");
    await expect(page.locator(".totals")).toContainText("15.60");
    await expect(page.locator(".totals")).toContainText("135.60");

    await page.getByRole("button", { name: /保存（覆盖草稿）|保存草稿/ }).click();
    await expect(page.getByText("报价已保存", { exact: true })).toBeVisible({ timeout: 15_000 });
    expect(quotePosts.length, "应恰好发出 1 次建报价请求").toBe(1);

    // 服务端事实：1 条草稿 + 金额与预览一致
    const quotes = await listQuotes(api, order.orderId);
    expect(quotes).toHaveLength(1);
    expect(quotes[0].status).toBe("DRAFT");
    expect(quotes[0].amountNet).toBe("120.00");
    expect(quotes[0].amountGross, "服务端总额必须与前端预览一致（R47）").toBe("135.60");

    // 页面刷新后仍显示草稿（不是本地状态假象）
    await page.reload({ waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    await expect(page.getByText("第 1 版 · 草稿")).toBeVisible();
  });

  test("必填校验：缺名称时不发请求，且给出字段级提示", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToQuoting(api, order, suffix);

    const quotePosts: string[] = [];
    page.on("request", (request) => {
      if (request.method() === "POST" && request.url().includes("/quotes")) {
        quotePosts.push(request.url());
      }
    });

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    await page.getByRole("button", { name: /新建报价|修改草稿|重新报价/ }).first().click();
    await page.locator("#q-price-0").fill("120.00");
    await page.getByRole("button", { name: /保存（覆盖草稿）|保存草稿/ }).click();

    await expect(page.getByRole("alert")).toContainText("名称必填");
    expect(quotePosts.length, "前端校验未通过时不得发请求").toBe(0);
    expect(await listQuotes(api, order.orderId)).toHaveLength(0);
  });

  test("发送报价：重复点击不产生第二个版本", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToQuoting(api, order, suffix);

    // 前置：先建一个草稿（通过 API，页面只测"发送"）
    const detail = await orderDetail(api, order.orderId);
    const created = await api.post(`/api/orders/${order.orderId}/quotes`, {
      headers: { "Idempotency-Key": `e2e-pre-quote-${suffix}` },
      data: {
        items: [{ itemType: 1, name: "更换电源键组件", unit: "个", unitPrice: "120.00", qty: "1.00" }],
        taxRate: "0.13",
        expectedVersion: detail.version as number,
        requestId: `req-e2e-pre-quote-${suffix}`
      }
    });
    expect(((await created.json()) as { code: number }).code).toBe(0);

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    const sendButton = page.getByRole("button", { name: "发送给客户" });
    await expect(sendButton).toBeVisible();

    // 人为把发送响应延迟 800ms，制造"提交中"窗口：这样才能确定地验证"重复点击被挡住"，
    // 而不是靠两次真实点击的竞速（不稳定的测试等于没有测试）。
    await page.route("**/api/orders/*/quotes/*/send", async (route) => {
      await new Promise((resolve) => setTimeout(resolve, 800));
      await route.continue();
    });

    await sendButton.click();
    await expect(sendButton, "提交中按钮应进入 loading/disabled").toBeDisabled();
    // 强制再点一次：disabled 的按钮不会触发 click handler，因此不应产生第二个请求
    await sendButton.click({ force: true }).catch(() => undefined);
    await expect(page.getByText("报价已发送", { exact: true })).toBeVisible({ timeout: 15_000 });
    await page.unroute("**/api/orders/*/quotes/*/send");

    const quotes = await listQuotes(api, order.orderId);
    expect(quotes, "重复点击不得产生第二个报价版本").toHaveLength(1);
    expect(quotes[0].status).toBe("SENT");
    const after = await orderDetail(api, order.orderId);
    expect(after.quoteStatusCode).toBe(2);
  });

  test("客户确认：弹窗确认后工单进入 S40，报价变为 CONFIRMED", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToQuoting(api, order, suffix);

    // 前置：建并发送报价
    const detail = await orderDetail(api, order.orderId);
    const created = await api.post(`/api/orders/${order.orderId}/quotes`, {
      headers: { "Idempotency-Key": `e2e-pre-quote2-${suffix}` },
      data: {
        items: [{ itemType: 1, name: "更换电源键组件", unit: "个", unitPrice: "120.00", qty: "1.00" }],
        taxRate: "0.13",
        expectedVersion: detail.version as number,
        requestId: `req-e2e-pre-quote2-${suffix}`
      }
    });
    const createdBody = (await created.json()) as { data: { versionId: number } };
    const afterCreate = await orderDetail(api, order.orderId);
    await api.post(`/api/orders/${order.orderId}/quotes/${createdBody.data.versionId}/send`, {
      headers: { "Idempotency-Key": `e2e-pre-send-${suffix}` },
      data: { expectedVersion: afterCreate.version as number, requestId: `req-e2e-pre-send-${suffix}` }
    });

    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    await page.getByRole("button", { name: "记录客户确认" }).click();

    const dialog = page.getByRole("dialog");
    await expect(dialog).toBeVisible();
    await expect(dialog).toContainText("确认并开工");
    await page.getByRole("button", { name: "确认并开工" }).click();

    await expect(page.getByText("客户已确认报价", { exact: true })).toBeVisible({ timeout: 15_000 });
    await expect.poll(async () => (await orderDetail(api, order.orderId)).statusCode).toBe(40);
    const quotes = await listQuotes(api, order.orderId);
    expect(quotes[0].status).toBe("CONFIRMED");
  });

  test("版本冲突：页面持有旧版本时写入被拒绝，界面明确提示且不落库", async ({ page }) => {
    const suffix = uniqueSuffix();
    await login(page);
    const api = await apiContext(page);
    const order = await createOrder(api, suffix);
    await advanceToQuoting(api, order, suffix);

    // 前置：先有草稿（version = N）
    const detail = await orderDetail(api, order.orderId);
    const created = await api.post(`/api/orders/${order.orderId}/quotes`, {
      headers: { "Idempotency-Key": `e2e-race-${suffix}` },
      data: {
        items: [{ itemType: 1, name: "草稿", unit: "个", unitPrice: "100.00", qty: "1.00" }],
        taxRate: "0.13",
        expectedVersion: detail.version as number,
        requestId: `req-race-${suffix.slice(-8)}`
      }
    });
    const createdRaw = (await created.json()) as { code: number; data: { versionId: number } };
    expect(createdRaw.code, "前置建草稿应成功").toBe(0);
    const createdBody = createdRaw;

    // 页面加载：此时页面持有 version = N、且看到 DRAFT
    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    await expect(page.getByRole("button", { name: "发送给客户" })).toBeVisible();

    // 页面打开后，用 API 把这份草稿发出去（version -> N+1，状态 -> SENT）
    const afterCreate = await orderDetail(api, order.orderId);
    const sent = await api.post(`/api/orders/${order.orderId}/quotes/${createdBody.data.versionId}/send`, {
      headers: { "Idempotency-Key": `e2e-race-send-${suffix}` },
      data: { expectedVersion: afterCreate.version as number, requestId: `req-rs-${suffix.slice(-8)}` }
    });
    expect(((await sent.json()) as { code: number }).code, "前置发送应成功").toBe(0);

    // 页面仍持旧版本，再点"发送" -> 后端拒绝
    await page.getByRole("button", { name: "发送给客户" }).click();
    const alert = page.getByRole("alert");
    await expect(alert).toBeVisible({ timeout: 15_000 });
    await expect(alert).toContainText("发送报价未完成");
    await expect(alert).toContainText(/草稿|记录已被更新/);
    await expect(alert).not.toContainText("DRAFT");

    // 服务端事实：仍然只有 1 条报价且已是 SENT（页面的过期写入没有产生第二个版本）
    const quotes = await listQuotes(api, order.orderId);
    expect(quotes).toHaveLength(1);
    expect(quotes[0].status).toBe("SENT");
    expect((await orderDetail(api, order.orderId)).quoteStatusCode).toBe(2);
  });
});
