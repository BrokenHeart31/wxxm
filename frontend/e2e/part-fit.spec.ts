import { expect, test, type APIRequestContext, type APIResponse } from "@playwright/test";
import type { PartItem, PartStockView, QuoteVersion } from "../src/api/types";
import type { DeviceKind } from "../src/utils/deviceKind";
import { advanceToQuoting, apiFor, loginAs, orderDetail, uniqueSuffix } from "./support";

test.use({ reducedMotion: "reduce" });

async function data<T>(response: APIResponse): Promise<T> {
  expect(response.ok()).toBeTruthy();
  const body = (await response.json()) as { code: number; msg: string; data: T };
  expect(body.code, body.msg).toBe(0);
  return body.data;
}

async function createTypedOrder(api: APIRequestContext, suffix: string, deviceKind: DeviceKind, model: string) {
  return data<{ orderId: number; orderNo: string }>(await api.post("/api/orders", {
    headers: { "Idempotency-Key": `fit-create-${suffix}` },
    data: {
      customer: { name: "配件验收", phone: `139${suffix.slice(0, 8)}`, type: 1 },
      device: { brand: "DemoWorks", model, sn: `FIT-${suffix}`, deviceKind, purchaseDate: "2026-06-01", warrantyMonths: 24 },
      faultDesc: "记录配件及库存流转的验收样本", requestId: `fit-create-${suffix}`
    }
  }));
}

async function parts(api: APIRequestContext, query: Record<string, string | number | boolean>) {
  return (await data<{ records: PartItem[] }>(await api.get("/api/parts", { params: query }))).records;
}

async function stock(api: APIRequestContext, id: number) {
  const value = await data<PartStockView>(await api.get(`/api/parts/${id}/stock`));
  return { onHand: Number(value.qtyOnHand), reserved: Number(value.qtyReserved), available: Number(value.available) };
}

async function quotes(api: APIRequestContext, orderId: number): Promise<QuoteVersion[]> {
  return (await data<{ records: QuoteVersion[] }>(await api.get(`/api/orders/${orderId}/quotes`))).records;
}

for (const [kind, model, sku] of [
  ["LAPTOP", "RepairBook 14", "DEMO-LAPTOP-FAN"],
  ["PHONE", "Pocket 6", "DEMO-PHONE-BATTERY"],
  ["TABLET", "Slate 11", "DEMO-TABLET-TOUCH"]
] as const) {
  test(`${kind} 报价选件到库存预留、释放、消耗和退回`, async ({ page }, testInfo) => {
    const api = await apiFor("admin");
    try {
      const suffix = uniqueSuffix();
      const order = await createTypedOrder(api, suffix, kind, model);
      await advanceToQuoting(api, order, suffix);
      const candidates = await parts(api, { orderId: order.orderId, size: 100 });
      const part = candidates.find((candidate) => candidate.code === sku)!;
      const pending = candidates.find((candidate) => candidate.compatibility === "UNCONFIRMED")!;
      expect(candidates.every((candidate) => candidate.deviceKind === kind)).toBeTruthy();
      expect(part).toMatchObject({ compatibility: "MATCHED", selectable: true, compatibleModel: model });
      expect(pending.selectable).toBe(false);
      expect(await parts(api, { deviceKind: kind, category: part.category! })).toEqual(expect.arrayContaining([expect.objectContaining({ code: sku })]));

      await loginAs(page, "admin");
      await page.goto(`/orders/${order.orderId}`);
      await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
      const quote = page.getByRole("region", { name: "报价写操作" });
      await quote.getByRole("button", { name: "新建报价", exact: true }).click();
      await expect(quote.locator(`#q-part option[value="${pending.partId}"]`)).toBeDisabled();
      await quote.locator("#q-part").selectOption(String(part.partId));
      await quote.getByRole("button", { name: "加入配件", exact: true }).click();
      await quote.getByRole("button", { name: "保存草稿", exact: true }).click();
      await expect.poll(async () => (await quotes(api, order.orderId))[0]?.items[0]?.partId).toBe(part.partId);
      const before = await stock(api, part.partId);

      const ledger = page.getByRole("region", { name: "配件台账" });
      await ledger.locator("#pm-part").selectOption(String(part.partId));
      if (kind === "LAPTOP") {
        await ledger.locator("#pm-qty").fill("9999.00");
        await ledger.getByRole("button", { name: "预留", exact: true }).click();
        await expect(ledger.getByRole("alert")).toContainText("当前可用");
        expect(await stock(api, part.partId)).toEqual(before);
        await page.screenshot({ path: testInfo.outputPath("inventory-insufficient.png") });
      }
      await ledger.locator("#pm-qty").fill("2.00");
      await ledger.getByRole("button", { name: "预留", exact: true }).click();
      await expect.poll(() => stock(api, part.partId)).toEqual({ ...before, reserved: before.reserved + 2, available: before.available - 2 });

      await ledger.locator("#pm-source").selectOption("ledger");
      await ledger.locator("#pm-part").selectOption(String(part.partId));
      await ledger.locator("#pm-qty").fill("1.00");
      if (kind === "LAPTOP") {
        await ledger.getByRole("button", { name: "退回", exact: true }).click();
        await expect(ledger.getByRole("alert")).toContainText("待客户确认");
        await expect(ledger.getByRole("alert")).toContainText("服务经理");
        await page.screenshot({ path: testInfo.outputPath("return-state-rejected.png") });
      }

      await quote.getByRole("button", { name: "发送给客户", exact: true }).click();
      await quote.getByRole("button", { name: "记录客户确认", exact: true }).click();
      await page.getByRole("dialog").getByRole("button", { name: "确认并开工", exact: true }).click();
      await expect.poll(async () => (await orderDetail(api, order.orderId)).statusCode).toBe(40);
      await ledger.locator("#pm-source").selectOption("ledger");
      await ledger.locator("#pm-part").selectOption(String(part.partId));
      await ledger.locator("#pm-qty").fill("1.00");
      await ledger.getByRole("button", { name: "释放", exact: true }).click();
      await expect.poll(() => stock(api, part.partId)).toEqual({ ...before, reserved: before.reserved + 1, available: before.available - 1 });
      await ledger.getByRole("button", { name: "消耗", exact: true }).click();
      await expect.poll(() => stock(api, part.partId)).toEqual({ ...before, onHand: before.onHand - 1, available: before.available - 1 });
      await ledger.getByRole("button", { name: "退回", exact: true }).click();
      await expect.poll(() => stock(api, part.partId)).toEqual(before);
      const current = (await quotes(api, order.orderId))[0];
      expect(current.status).toBe("CONFIRMED");
      expect(current.items[0]).toMatchObject({ partId: part.partId, name: part.name });
      await testInfo.attach("order-evidence", { body: JSON.stringify({ ...order, sku, before, hash: current.snapshotHash }), contentType: "application/json" });
      await page.screenshot({ path: testInfo.outputPath(`${kind}-part-ledger.png`) });
    } finally {
      await api.dispose();
    }
  });
}

test("配件目录区分跨类、同类不同型号和待确认，旧目录仍可读", async () => {
  const api = await apiFor("admin");
  try {
    const suffix = uniqueSuffix();
    const order = await createTypedOrder(api, suffix, "PHONE", "Pocket 6B");
    const before = await parts(api, { orderId: order.orderId });
    expect(before.find((item) => item.code === "DEMO-PHONE-BATTERY")).toMatchObject({ compatibility: "INCOMPATIBLE", selectable: false });
    expect(before.find((item) => item.code === "DEMO-PHONE-SPEAKER")).toMatchObject({ compatibility: "UNCONFIRMED", selectable: false });
    const detail = await orderDetail(api, order.orderId);
    await data(await api.patch(`/api/orders/${order.orderId}`, {
      headers: { "Idempotency-Key": `fit-kind-${suffix}` },
      data: { expectedVersion: detail.version, device: { model: "RepairBook 14", deviceKind: "LAPTOP" }, requestId: `fit-kind-${suffix}` }
    }));
    const laptop = await parts(api, { orderId: order.orderId });
    expect(laptop.every((item) => item.deviceKind === "LAPTOP")).toBeTruthy();
    expect(laptop.find((item) => item.code === "DEMO-LAPTOP-FAN")).toMatchObject({ compatibility: "MATCHED", selectable: true });
    const reloaded = await orderDetail(api, order.orderId);
    await data(await api.patch(`/api/orders/${order.orderId}`, {
      headers: { "Idempotency-Key": `fit-edit-${suffix}` },
      data: { expectedVersion: reloaded.version, device: { model: "Pocket 6", deviceKind: "PHONE" }, requestId: `fit-edit-${suffix}` }
    }));
    expect((await parts(api, { orderId: order.orderId })).find((item) => item.code === "DEMO-PHONE-BATTERY")).toMatchObject({ compatibility: "MATCHED", selectable: true });
    await advanceToQuoting(api, order, suffix);
    const across = (await parts(api, { keyword: "DEMO-LAPTOP-FAN" }))[0];
    const pending = before.find((item) => item.code === "DEMO-PHONE-SPEAKER")!;
    for (const part of [across, pending]) {
      const detailNow = await orderDetail(api, order.orderId);
      const result = await api.post(`/api/orders/${order.orderId}/quotes`, {
        headers: { "Idempotency-Key": `fit-quote-${part.partId}-${suffix}` },
        data: { items: [{ itemType: 2, partId: part.partId, unitPrice: "10.00", qty: "1.00" }],
          taxRate: "0.13", expectedVersion: detailNow.version, requestId: `fit-quote-${part.partId}-${suffix}` }
      });
      expect((await result.json()).code).toBe(4103);
      const reserve = await api.post(`/api/orders/${order.orderId}/parts/reservations`, {
        headers: { "Idempotency-Key": `fit-stock-${part.partId}-${suffix}` },
        data: { items: [{ partId: part.partId, qty: "1.00" }], requestId: `fit-stock-${part.partId}-${suffix}` }
      });
      expect((await reserve.json()).code).toBe(4103);
    }
    expect(await quotes(api, order.orderId)).toEqual([]);
    expect((await parts(api, {})).some((item) => item.deviceKind === null)).toBeTruthy();
  } finally {
    await api.dispose();
  }
});
