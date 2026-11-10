import { test, expect, type APIRequestContext, type Page } from "@playwright/test";
import { apiFor, loginAs } from "./support";

/**
 * 运营总览的数据口径核对（`T-P311` / 独立验收）。
 *
 * <p>**为什么单独立这一组**：上一轮出现过"顶部调度 127 / KPI 待处理 126"看起来矛盾的现象。
 * 结论是两者口径不同（调度不含诊断中、含待交付），但**只看截图无法证明**。这里把页面上的每个数字
 * 与真实 API 逐项对齐，并锁死三条性质：
 * <ol>
 *   <li>逐态 COUNT 之和 == 全量 total（状态集合是划分，不重不漏）；</li>
 *   <li>调度总数 == 待确认 + 待质检 + 待交付，且三列之间的工单 id **不重叠**；</li>
 *   <li>分页自洽：`total` 与 `size` 无关；`pages = ceil(total/size)`。</li>
 * </ol>
 *
 * <p>**不做**手工加总截图数字——所有期望值都来自接口，页面只是被比较的一方。
 */
const STATUS = [10, 20, 30, 40, 50, 60, 70, 80] as const;

async function countOf(api: APIRequestContext, code: number): Promise<number> {
  const response = await api.get("/api/orders", { params: { status: code, size: 1 } });
  const body = (await response.json()) as { code: number; data: { total: number } };
  expect(body.code).toBe(0);
  return body.data.total;
}

async function kpi(page: Page, label: string): Promise<number> {
  const card = page.locator(".stat", { hasText: label }).first();
  const text = (await card.locator(".stat__value").innerText()).trim();
  return Number(text.replace(/[^\d.-]/g, ""));
}

test.describe("运营总览数据口径", () => {
  test("页面每个数字都能由 API 复算，且 126/135 的差异有确定来源", async ({ page }) => {
    const api = await apiFor("manager");
    const counts = {} as Record<number, number>;
    for (const code of STATUS) {
      counts[code] = await countOf(api, code);
    }
    const allResponse = await api.get("/api/orders", { params: { size: 1 } });
    const all = ((await allResponse.json()) as { data: { total: number } }).data.total;

    // ① 状态集合是划分：逐态之和 == 全量
    const sum = STATUS.reduce((acc, code) => acc + counts[code], 0);
    expect(sum, `逐态之和 ${sum} 应等于全量 ${all}`).toBe(all);

    await loginAs(page, "manager");
    await expect(page.getByRole("heading", { name: "待处理调度" })).toBeVisible();

    // ② KPI 与 API 对齐
    expect(await kpi(page, "全部工单")).toBe(all);
    const pending = counts[20] + counts[30] + counts[50];
    expect(await kpi(page, "待处理"), "待处理 = 诊断中 + 待确认 + 待质检").toBe(pending);
    expect(await kpi(page, "维修中")).toBe(counts[40]);
    expect(await kpi(page, "待交付")).toBe(counts[60]);

    // ③ 调度区：总数与三列计数
    const dispatchTotal = Number((await page.locator(".dispatch__total strong").innerText()).trim());
    const expectedDispatch = counts[30] + counts[50] + counts[60];
    expect(dispatchTotal, "调度 = 待确认 + 待质检 + 待交付").toBe(expectedDispatch);
    const columnCounts = await page.locator(".dispatch__count").allInnerTexts();
    expect(columnCounts.map((text) => Number(text.trim()))).toEqual([counts[30], counts[50], counts[60]]);

    // ④ 两个口径成员不同 → 数值差异可解释（不是"少算了几单"）
    expect(dispatchTotal - pending, "差值应恰为 待交付 − 诊断中").toBe(counts[60] - counts[20]);

    // ⑤ 三列工单 id 互不重叠（同一单不能同时"待确认"和"待质检"）
    const ids = await page.locator(".dispatch__link").evaluateAll((links) =>
      links.map((link) => (link as HTMLAnchorElement).getAttribute("href") ?? "")
    );
    expect(new Set(ids).size, "调度列内不应出现重复工单").toBe(ids.length);

    // ⑥ 页面上的口径公式确实写出来了（避免又变成"只有数字没有解释"）
    await expect(page.locator(".dispatch__formula")).toContainText("「待处理");
    await expect(page.locator(".dispatch__formula-note")).toContainText("数字不相等是正常的");
  });

  test("分页自洽：total 与 size 无关，pages = ceil(total/size)", async ({ page }) => {
    const api = await apiFor("manager");
    const sizes = [1, 10, 20, 50];
    const totals: number[] = [];
    const pages: number[] = [];
    for (const size of sizes) {
      const response = await api.get("/api/orders", { params: { current: 1, size } });
      const body = (await response.json()) as { code: number; data: { total: number; pages: number } };
      expect(body.code).toBe(0);
      totals.push(body.data.total);
      pages.push(body.data.pages);
    }
    expect(new Set(totals).size, `不同 size 下 total 必须一致：${totals.join(",")}`).toBe(1);
    const total = totals[0];
    const expectedPages = sizes.map((size) => Math.ceil(total / size));
    expect(pages, `pages 应为 ceil(total/size)=${expectedPages.join(",")}`).toEqual(expectedPages);

    // UI：列表页"共 N 单"与接口 total 一致
    await loginAs(page, "manager");
    await page.goto("/orders", { waitUntil: "networkidle" });
    const uiTotal = Number((await page.locator(".result-count strong").innerText()).replace(/[^\d]/g, ""));
    expect(uiTotal, "列表页总数应等于接口 total").toBe(total);
  });

  test("最近工单按创建时间倒序，且与接口首屏一致", async ({ page }) => {
    const api = await apiFor("manager");
    const response = await api.get("/api/orders", { params: { size: 6 } });
    const body = (await response.json()) as {
      data: { records: Array<{ orderNo: string; createdAt: string }> };
    };
    const records = body.data.records;
    // 服务端排序：createdAt 倒序（同刻按 id 倒序）
    const times = records.map((row) => new Date(row.createdAt).getTime());
    expect([...times].sort((a, b) => b - a), "接口本身应按创建时间倒序").toEqual(times);

    await loginAs(page, "manager");
    const uiNos = await page.locator(".recent-table tbody tr .order-link").allInnerTexts();
    expect(uiNos.map((text) => text.trim())).toEqual(records.map((row) => row.orderNo));
  });

  test("库存告警数与配件接口一致（可用量 ≤ 3）", async ({ page }) => {
    const api = await apiFor("manager");
    const partsResponse = await api.get("/api/parts", { params: { size: 100 } });
    const parts = ((await partsResponse.json()) as {
      data: { records: Array<{ partId: number }> };
    }).data.records;
    let risky = 0;
    for (const part of parts.slice(0, 60)) {
      const stockResponse = await api.get(`/api/parts/${part.partId}/stock`);
      const stock = ((await stockResponse.json()) as { data: { available: string; stockInitialized: boolean } }).data;
      // 未初始化库存是“未知”，不能误报为缺货/低库存（与页面 riskLevel 同口径）。
      if (stock.stockInitialized && Number(stock.available) <= 3) {
        risky += 1;
      }
    }

    await loginAs(page, "manager");
    expect(await kpi(page, "库存告警"), "KPI 应与逐件可用量计算一致").toBe(risky);
  });
});
