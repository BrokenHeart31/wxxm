import { expect, test, type Page } from "@playwright/test";
import { apiFor, createOrder, loginAs, uniqueSuffix } from "./support";

test.use({ reducedMotion: "reduce" });

async function openCreate(page: Page, brand: string, model: string, suffix: string) {
  await page.goto("/orders");
  await page.getByRole("button", { name: "新建维修单", exact: true }).click();
  const drawer = page.getByRole("dialog");
  await drawer.getByRole("button", { name: "新客户", exact: true }).click();
  for (const [field, value] of Object.entries({
    name: "设备类型验收", phone: `139${suffix.slice(0, 8)}`, brand, model, sn: `KIND-${suffix}`, fault: "设备类型验收样本"
  })) {
    await drawer.locator(`#create-${field}`).fill(value);
  }
  return drawer;
}

async function openStructure(page: Page, url: string) {
  await page.goto(url);
  await page.getByRole("tab", { name: "设备结构", exact: true }).click();
  return page.getByRole("region", { name: "设备三维结构", exact: true });
}

for (const [model, kind] of [["MacBook Pro 14", "LAPTOP"], ["iPhone 13", "PHONE"], ["iPad Air 5", "TABLET"]] as const) {
  test(`${model} 的建单、档案和工单固定使用 ${kind} 模板`, async ({ page }, testInfo) => {
    const suffix = uniqueSuffix();
    await loginAs(page, "admin");
    const drawer = await openCreate(page, "Apple 苹果", model, suffix);
    await expect(drawer.getByRole("combobox", { name: /^设备类型/ })).toHaveValue(kind);
    await drawer.getByRole("button", { name: "建单", exact: true }).click();
    await page.waitForURL(/\/orders\/\d+$/);
    const orderUrl = page.url();
    const panel = await openStructure(page, orderUrl);
    await expect(panel).toHaveAttribute("data-device-kind", kind);
    await expect(panel.locator('[data-asset-source="glb"]')).toBeVisible({ timeout: 25_000 });
    await page.screenshot({ path: testInfo.outputPath(`${kind}-order.png`) });

    await page.goto("/devices");
    await page.locator("#device-sn").fill(`KIND-${suffix}`);
    await page.getByRole("button", { name: "查询", exact: true }).click();
    const row = page.getByRole("row").filter({ hasText: `KIND-${suffix}` });
    await row.getByRole("button", { name: `查看 ${model} 的 3D 结构`, exact: true }).click();
    await expect(page.getByRole("dialog").locator(`[data-device-kind="${kind}"]`)).toBeVisible();
    await page.screenshot({ path: testInfo.outputPath(`${kind}-archive.png`) });
  });
}

test("无匹配可手选，同名需选择，冲突需确认，设备更正刷新模型且 GLB 失败仍可查看", async ({ page }) => {
  await loginAs(page, "admin");
  const drawer = await openCreate(page, "微软 Microsoft", "Surface Pro", uniqueSuffix());
  const kind = drawer.getByRole("combobox", { name: /^设备类型/ });
  await expect(drawer.getByText(/有多条同名型号/)).toBeVisible();
  await expect(kind).toHaveValue("");
  await drawer.locator("#create-model").fill("验收自定义型号");
  await expect(drawer.getByText(/没有匹配型号/)).toBeVisible();
  await kind.selectOption("LAPTOP");
  await drawer.getByRole("button", { name: "建单", exact: true }).click();
  await page.waitForURL(/\/orders\/\d+$/);

  await page.getByRole("tab", { name: "设备结构", exact: true }).click();
  await page.getByRole("button", { name: "修改设备型号与类型", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.locator("#edit-device-model").fill("Surface Pro 9");
  await expect(dialog.getByText(/目录匹配为平板/)).toBeVisible();
  const save = dialog.getByRole("button", { name: "保存设备资料", exact: true });
  await expect(save).toBeDisabled();
  await dialog.getByRole("checkbox", { name: /已核对实际设备/ }).check();
  await expect(save).toBeEnabled();
  await dialog.getByRole("combobox", { name: /^设备类型/ }).selectOption("TABLET");
  await page.route(/\/assets\/repair-models\/tablet-generic-v\d+\.glb(?:\?.*)?$/, (route) => route.abort());
  await save.click();
  const panel = page.getByRole("region", { name: "设备三维结构", exact: true });
  await expect(panel).toHaveAttribute("data-device-kind", "TABLET");
  await expect(panel.getByRole("complementary", { name: "部件清单" })).toBeVisible();
  await expect(panel.locator('[data-asset-source="parts"]')).toBeVisible();
});

test("未匹配类型的档案没有空结构弹窗，工单提示核对类型", async ({ page }) => {
  const api = await apiFor("admin");
  try {
    const suffix = uniqueSuffix();
    const order = await createOrder(api, suffix);
    await loginAs(page, "admin");
    const panel = await openStructure(page, `/orders/${order.orderId}`);
    await expect(page.getByText("设备类型待确认", { exact: true }).last()).toBeVisible();
    await expect(panel).toHaveCount(0);
    await page.goto("/devices");
    await page.locator("#device-sn").fill(`E2E-SN-${suffix}`);
    await page.getByRole("button", { name: "查询", exact: true }).click();
    const row = page.getByRole("row").filter({ hasText: `E2E-SN-${suffix}` });
    await expect(row.getByText("待确认类型", { exact: true })).toBeVisible();
    await expect(row.getByRole("button", { name: /3D 结构/ })).toHaveCount(0);
    await expect(page.getByRole("dialog")).toHaveCount(0);
  } finally {
    await api.dispose();
  }
});

test("建单响应丢失后原表重试，回到同一张维修单", async ({ page }) => {
  await loginAs(page, "admin");
  const drawer = await openCreate(page, "Apple 苹果", "iPhone 13", uniqueSuffix());
  await expect(drawer.getByRole("combobox", { name: /^设备类型/ })).toHaveValue("PHONE");

  let savedId = 0;
  let attempts = 0;
  let key: string | undefined;
  let body: string | null = null;
  await page.route("**/api/orders", async (route) => {
    const request = route.request();
    if (request.method() !== "POST") return route.continue();
    attempts++;
    if (attempts === 1) {
      key = request.headers()["idempotency-key"];
      body = request.postData();
      const response = await route.fetch();
      savedId = (await response.json()).data.orderId;
      return route.abort("failed");
    }
    expect(request.headers()["idempotency-key"]).toBe(key);
    expect(request.postData()).toBe(body);
    return route.continue();
  });
  const submit = drawer.getByRole("button", { name: "建单", exact: true });
  await submit.click();
  await expect(drawer.getByText(/没有收到建单确认/)).toBeVisible();
  expect(savedId).toBeGreaterThan(0);
  expect(key).toBeTruthy();
  await submit.click();
  await page.waitForURL("**/orders/" + savedId);
  await page.reload();
  await expect(page.getByRole("tab", { name: "设备结构", exact: true })).toBeVisible();
  expect(attempts).toBe(2);
});
