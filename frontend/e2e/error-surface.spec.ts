import { expect, test } from "@playwright/test";
import { advanceToQuoting, apiFor, createOrder, listQuotes, loginAs, uniqueSuffix } from "./support";

test("建单缺少型号，提示贴近对应字段并保留已填写内容", async ({ page }, testInfo) => {
  await loginAs(page, "admin");
  await page.goto("/orders");
  await page.getByRole("button", { name: "新建维修单", exact: true }).click();
  const drawer = page.getByRole("dialog");
  await drawer.getByRole("button", { name: "新客户", exact: true }).click();
  await drawer.locator("#create-name").fill("表单验收");
  await drawer.locator("#create-phone").fill(`139${uniqueSuffix().slice(0, 8)}`);
  await drawer.getByRole("button", { name: "建单", exact: true }).click();
  const modelField = drawer.locator(".field").filter({ has: page.locator("#create-model") });
  await expect(modelField.getByRole("alert")).toContainText("请填写具体型号");
  await expect(drawer.locator("#create-name")).toHaveValue("表单验收");
  await page.screenshot({ path: testInfo.outputPath("create-field-error.png") });
});

test("设备档案遭服务端拒绝后离开受限页面，系统异常提供处理指引", async ({ page }, testInfo) => {
  await loginAs(page, "admin");
  await page.route(/\/api\/devices\?/, (route) => route.fulfill({ status: 403, json: { code: 403, msg: "缺少 device:read" } }));
  await page.goto("/devices");
  await expect(page).toHaveURL(/\/workspace$/);
  await expect(page.getByRole("heading", { name: "工作台", exact: true })).toBeVisible();
  await expect(page.getByRole("heading", { name: "设备档案", exact: true })).toHaveCount(0);

  await page.route("**/api/admin/config", (route) => route.fulfill({ status: 503, json: { code: 500, msg: "SQL error: stacktrace" } }));
  await page.goto("/system/config");
  const message = page.getByText(/加载系统设置未完成/);
  await expect(message).toContainText("联系系统管理员");
  await expect(message).not.toContainText(/SQL|503|stacktrace/);
  await page.screenshot({ path: testInfo.outputPath("settings-outage.png") });
});

test("保存报价遇到网络中断时提示先核对记录并保留草稿", async ({ page }, testInfo) => {
  const api = await apiFor("admin");
  try {
    const suffix = uniqueSuffix();
    const order = await createOrder(api, suffix);
    await advanceToQuoting(api, order, suffix);
    await loginAs(page, "admin");
    await page.goto(`/orders/${order.orderId}`);
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    const quote = page.getByRole("region", { name: "报价写操作" });
    await quote.getByRole("button", { name: "新建报价", exact: true }).click();
    await quote.locator("#q-name-0").fill("诊断服务");
    await quote.locator("#q-price-0").fill("150.00");
    await page.route(`**/api/orders/${order.orderId}/quotes`, (route) =>
      route.request().method() === "POST" ? route.abort() : route.continue());
    await quote.getByRole("button", { name: "保存草稿", exact: true }).click();
    await expect(quote.getByRole("alert")).toContainText("先刷新相关记录核对结果");
    await expect(quote.locator("#q-name-0")).toHaveValue("诊断服务");
    expect(await listQuotes(api, order.orderId)).toEqual([]);
    await page.screenshot({ path: testInfo.outputPath("quote-uncertain.png") });
  } finally {
    await api.dispose();
  }
});
