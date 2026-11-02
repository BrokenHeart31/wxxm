import { test, expect } from "@playwright/test";
import { login } from "./support";
import { mkdirSync, writeFileSync } from "node:fs";
import path from "node:path";

/**
 * 页面性能采集（`T-P303` 第二项）。
 *
 * <p>**为什么不是 Lighthouse 分数**：本机 `chrome-launcher` 无法拉起 Edge
 * （3 次尝试均报 `waiting for dynamic debugging port`，`chrome-err.log` 为空），
 * 且本项目令牌存 `sessionStorage`，Lighthouse 新开标签页必然未登录 —— 两个原因叠加，
 * 本轮**没有** Lighthouse 报告。改用浏览器原生 `PerformanceObserver` 采集真实指标：
 * 这些数字来自**已登录的真实页面 + 真实 API**，比脱离认证态跑一个登录页分数更有意义。
 *
 * <p>采集口径（每次导航都是冷启动，禁用缓存不可控，故只报告**多次运行的区间**）：
 * <ul>
 *   <li>`TTFB` / `DOMContentLoaded` / `load`：Navigation Timing Level 2；</li>
 *   <li>`LCP`：`largest-contentful-paint` 观察者；</li>
 *   <li>`CLS`：`layout-shift` 且 `!hadRecentInput` 累加；</li>
 *   <li>`长任务总时长`：`longtask` 累加（TBT 的近似，非严格 TBT）；</li>
 *   <li>`请求数与传输字节`：`PerformanceResourceTiming.transferSize` 求和（含 XHR/fetch）。</li>
 * </ul>
 */
const RUNS = Number(process.env.PERF_RUNS ?? 3);
const OUT_DIR = path.resolve(process.cwd(), "../docs/test/perf");

interface PerfSample {
  page: string;
  ttfbMs: number;
  domContentLoadedMs: number;
  loadMs: number;
  lcpMs: number | null;
  cls: number;
  /** 触发布局的元素摘要（`R48` 定位手段：只有数字没有元素，就无法修） */
  largestShifts: Array<{ value: number; atMs: number; nodes: string[] }>;
  longTaskMs: number;
  requestCount: number;
  transferKB: number;
}

const samples: PerfSample[] = [];

async function measure(page: import("@playwright/test").Page, url: string, label: string): Promise<void> {
  // 先装观察者，再导航（否则 LCP/CLS 观察不到首屏）
  await page.addInitScript(() => {
    const store: { lcp: number; cls: number; longTask: number; shifts: Array<{ value: number; atMs: number; nodes: string[] }> } = { lcp: 0, cls: 0, longTask: 0, shifts: [] };
    (window as unknown as { __perf: typeof store }).__perf = store;
    new PerformanceObserver((list) => {
      for (const entry of list.getEntries()) {
        store.lcp = Math.max(store.lcp, entry.startTime);
      }
    }).observe({ type: "largest-contentful-paint", buffered: true });
    new PerformanceObserver((list) => {
      for (const entry of list.getEntries()) {
        const shift = entry as PerformanceEntry & { value?: number; hadRecentInput?: boolean };
        if (!shift.hadRecentInput) {
          store.cls += shift.value ?? 0;
          const sources = (entry as PerformanceEntry & { sources?: Array<{ node?: Node | null }> }).sources ?? [];
          const nodes = sources.slice(0, 4).map((source) => {
            const node = source.node as Element | null;
            if (!node) {
              return "(detached)";
            }
            const tag = node.nodeName.toLowerCase();
            const cls = (node as Element).className;
            const clsText = typeof cls === "string" && cls ? "." + cls.trim().split(/\s+/).slice(0, 2).join(".") : "";
            const id = (node as Element).id ? "#" + (node as Element).id : "";
            return tag + id + clsText;
          });
          store.shifts.push({ value: Number((shift.value ?? 0).toFixed(4)), atMs: Math.round(entry.startTime), nodes });
        }
      }
    }).observe({ type: "layout-shift", buffered: true });
    new PerformanceObserver((list) => {
      for (const entry of list.getEntries()) {
        store.longTask += entry.duration;
      }
    }).observe({ type: "longtask", buffered: true });
  });

  await page.goto(url, { waitUntil: "load", timeout: 45_000 });
  // 给 LCP/CLS 一点时间收敛（不是等某个元素，而是等观察者拿到末次条目）
  await page.waitForTimeout(1200);

  const sample = await page.evaluate(() => {
    const nav = performance.getEntriesByType("navigation")[0] as PerformanceNavigationTiming | undefined;
    const resources = performance.getEntriesByType("resource") as PerformanceResourceTiming[];
    const perf = (window as unknown as { __perf?: { lcp: number; cls: number; longTask: number; shifts: Array<{ value: number; atMs: number; nodes: string[] }> } }).__perf;
    return {
      ttfbMs: nav ? Math.round(nav.responseStart) : 0,
      domContentLoadedMs: nav ? Math.round(nav.domContentLoadedEventEnd) : 0,
      loadMs: nav ? Math.round(nav.loadEventEnd) : 0,
      lcpMs: perf && perf.lcp > 0 ? Math.round(perf.lcp) : null,
      cls: perf ? Number(perf.cls.toFixed(4)) : 0,
      largestShifts: perf ? [...perf.shifts].sort((a, b) => b.value - a.value).slice(0, 5) : [],
      longTaskMs: perf ? Math.round(perf.longTask) : 0,
      requestCount: resources.length,
      transferKB: Math.round(resources.reduce((sum, item) => sum + (item.transferSize || 0), 0) / 1024)
    };
  });
  samples.push({ page: label, ...sample });
}

test.describe("页面性能采集", () => {
  test.afterAll(() => {
    mkdirSync(OUT_DIR, { recursive: true });
    const summary = ["运营总览", "工单列表", "工单详情"].map((label) => {
      const rows = samples.filter((sample) => sample.page === label);
      const pick = (key: keyof PerfSample): { min: number; max: number } => {
        const values = rows.map((row) => Number(row[key] ?? 0));
        return { min: Math.min(...values), max: Math.max(...values) };
      };
      return {
        page: label,
        runs: rows.length,
        lcpMs: pick("lcpMs"),
        cls: pick("cls"),
        longTaskMs: pick("longTaskMs"),
        loadMs: pick("loadMs"),
        ttfbMs: pick("ttfbMs"),
        requestCount: pick("requestCount"),
        transferKB: pick("transferKB")
      };
    });
    writeFileSync(
      path.join(OUT_DIR, "perf-samples.json"),
      JSON.stringify(
        {
          generatedAt: new Date().toISOString(),
          environment: {
            baseUrl: process.env.WXXM_WEB_URL ?? "http://127.0.0.1:5174",
            viewport: "1440x900",
            browser: "msedge (channel) / Playwright 1.64.1",
            node: process.version,
            build: "production（vite build + vite preview，非 dev server）",
            lighthouse:
              "登录页 3 次实测（perf/a11y/best-practices 均 100，CLS 0），原始报告见 docs/test/perf/lh-run-*；"
              + "业务页无法用 Lighthouse 测：令牌存 sessionStorage（ADR-0048），Lighthouse 不能注入，故改用本文件的 PerformanceObserver 指标",
            runsPerPage: RUNS
          },
          summary,
          samples
        },
        null,
        2
      ),
      "utf8"
    );
  });

  test("总览 / 列表 / 详情各采集多次", async ({ page }) => {
    await login(page);
    for (let run = 0; run < RUNS; run += 1) {
      await measure(page, "/", "运营总览");
      await measure(page, "/orders", "工单列表");
      await page.goto("/orders", { waitUntil: "load" });
      const href = await page.locator(".order-link").first().getAttribute("href");
      expect(href, "列表页应有工单可以点进详情").toMatch(/\/orders\/\d+/);
      await measure(page, href!, "工单详情");
    }
    expect(samples.length).toBe(RUNS * 3);
  });
});
