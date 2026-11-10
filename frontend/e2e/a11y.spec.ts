import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { mkdirSync, writeFileSync } from "node:fs";
import path from "node:path";
import { login } from "./support";

/**
 * axe 自动化无障碍扫描（`T-P303` 第一项）。
 *
 * <p>**这不是"无障碍合格证明"**：axe 只能覆盖可自动判定的子集（缺 label、对比度、ARIA 误用、
 * 重复 id 等），键盘操作、焦点顺序、屏幕阅读器语义仍需人工走查（见 `keyboard.spec.ts` 与报告 §7）。
 *
 * <p>**门槛策略**：`critical` / `serious` 一律失败（`A11Y_STRICT=1` 时）；
 * `moderate` / `minor` 记录进报告但不失败 —— 但**不允许因此忽略**，报告里逐条列出待评估。
 * 之所以用环境变量控制，是因为首次运行必须先建立基线（见 `docs/test/2026-10-29-t-p303-a11y-perf.md`）。
 */
const STRICT = process.env.A11Y_STRICT === "1";
const OUT_DIR = path.resolve(process.cwd(), "../docs/test/a11y");
const TAGS = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"];

interface ViolationRecord {
  page: string;
  id: string;
  impact: string;
  help: string;
  nodes: Array<{ target: string; html: string; summary: string }>;
}

const records: ViolationRecord[] = [];

async function scan(
  page: import("@playwright/test").Page,
  name: string,
  exclude: string[] = []
): Promise<void> {
  let builder = new AxeBuilder({ page }).withTags(TAGS);
  for (const selector of exclude) {
    builder = builder.exclude(selector);
  }
  // 等首屏揭示动画结束再扫描：opacity 过渡中的文字会被 axe 判成"对比度不足"（瞬时态，不是真实缺陷）。
  // 只等当前视口内的元素，避免等待首屏外的元素（它们本就保持初态）。
  await page
    .waitForFunction(() => {
      const inView = (el: Element): boolean => {
        const rect = el.getBoundingClientRect();
        return rect.top < window.innerHeight && rect.bottom > 0;
      };
      return [...document.querySelectorAll("[data-reveal]")].every(
        (el) => !inView(el) || getComputedStyle(el).opacity === "1"
      );
    }, undefined, { timeout: 4000 })
    .catch(() => {
      // 动画未在 4s 内完成：继续扫描（宁可记录，也不静默跳过）
    });

  // 等首屏揭示动画结束再扫描：opacity 过渡中的文字会被 axe 判成"对比度不足"（瞬时态，不是真实缺陷）。
  // 只等当前视口内的元素，避免等待首屏外的元素（它们本就保持初态）。
  await page
    .waitForFunction(() => {
      const inView = (el: Element): boolean => {
        const rect = el.getBoundingClientRect();
        return rect.top < window.innerHeight && rect.bottom > 0;
      };
      return [...document.querySelectorAll("[data-reveal]")].every(
        (el) => !inView(el) || getComputedStyle(el).opacity === "1"
      );
    }, undefined, { timeout: 4000 })
    .catch(() => {
      // 动画未在 4s 内完成：继续扫描（宁可记录，也不静默跳过）
    });

  const results = await builder.analyze();
  // 护栏：axe 必须在页面上真的跑过规则。若 passes 与 inapplicable 都是 0，
  // 说明注入失败或选择器把整页排除掉了 —— 此时"0 违规"是假绿，必须失败。
  expect(
    results.passes.length,
    `[${name}] axe 未产生任何通过项，扫描可能未生效（0 违规不可信）`
  ).toBeGreaterThan(0);
  for (const violation of results.violations) {
    records.push({
      page: name,
      id: violation.id,
      impact: violation.impact ?? "unknown",
      help: violation.help,
      nodes: violation.nodes.map((node) => ({
        target: node.target.join(" "),
        html: node.html.slice(0, 240),
        summary: (node.failureSummary ?? "").slice(0, 400)
      }))
    });
  }
  const blocking = results.violations.filter(
    (violation) => violation.impact === "critical" || violation.impact === "serious"
  );
  if (STRICT) {
    expect(
      blocking,
      `[${name}] critical/serious 违规：\n` +
        blocking.map((v) => `- ${v.id} (${v.impact}) ${v.help}\n  ${v.nodes[0]?.target?.join(" ")}`).join("\n")
    ).toHaveLength(0);
  }
}

test.describe("axe 无障碍扫描", () => {
  test.afterAll(() => {
    mkdirSync(OUT_DIR, { recursive: true });
    writeFileSync(
      path.join(OUT_DIR, "axe-violations.json"),
      JSON.stringify({ generatedAt: new Date().toISOString(), strict: STRICT, tags: TAGS, records }, null, 2),
      "utf8"
    );
  });

  test("登录页", async ({ page }) => {
    await page.goto("/login", { waitUntil: "domcontentloaded" });
    await expect(page.getByRole("heading", { name: "登录工作台" })).toBeVisible();
    await scan(page, "登录页");
  });

  test("运营总览", async ({ page }) => {
    await login(page);
    await expect(page.getByRole("heading", { name: "待处理调度" })).toBeVisible();
    await scan(page, "运营总览");
  });

  test("工单列表（含空状态）", async ({ page }) => {
    await login(page);
    await page.goto("/orders", { waitUntil: "networkidle" });
    await expect(page.locator(".order-link").first()).toBeVisible();
    await scan(page, "工单列表");

    await page.goto("/orders?orderNo=NO-SUCH-ORDER", { waitUntil: "networkidle" });
    await expect(page.getByText("没有匹配的工单")).toBeVisible();
    await scan(page, "工单列表-空状态");
  });

  test("工单详情-概览与动作抽屉", async ({ page }) => {
    await login(page);
    // 从列表点进第一张单：不依赖固定工单 id（数据可能被重置或替换）
    // 用 S40（维修中）样本：该状态一定有可执行动作，才能扫到动作抽屉
    await page.goto("/orders?status=40", { waitUntil: "networkidle" });
    const hasS40 = (await page.locator(".order-link").count()) > 0;
    await page.goto("/orders", { waitUntil: "networkidle" });
    await expect(page.locator(".order-link").first()).toHaveAttribute("href", /\/orders\/\d+/);
    const target = hasS40
      ? (await page.goto("/orders?status=40", { waitUntil: "networkidle" }),
        await page.locator(".order-link").first().getAttribute("href"))
      : await page.locator(".order-link").first().getAttribute("href");
    await page.goto(target!, { waitUntil: "networkidle" });
    await expect(page).toHaveURL(/\/orders\/\d+$/);
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    await scan(page, "工单详情-概览");

    if (hasS40) {
      // 展开动作抽屉后再扫（否则扫的是空壳）
      await page.getByRole("button", { name: /维修完成|回退一步/ }).first().click();
      await expect(page.getByRole("dialog")).toBeVisible();
      await scan(page, "工单详情-动作抽屉");
      await page.keyboard.press("Escape");
    } else {
      test.info().annotations.push({
        type: "未覆盖",
        description: "库内没有 S40 样本，动作抽屉未扫描（不是通过）"
      });
    }
  });

  test("报价面板与草稿表单", async ({ page }) => {
    await login(page);
    await page.goto("/orders/8200003", { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价", exact: true }).click();
    await expect(page.getByRole("heading", { name: "报价操作" })).toBeVisible();
    await scan(page, "工单详情-报价面板");

    await page.getByRole("button", { name: /新建报价|修改草稿|重新报价/ }).first().click();
    await expect(page.locator(".draft-form")).toBeVisible();
    await scan(page, "工单详情-报价草稿表单");
  });

  test("质检面板与录入表单", async ({ page }) => {
    await login(page);
    await page.goto("/orders/8200005", { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "质检与报告" }).click();
    await expect(page.getByRole("heading", { name: "质检", exact: true })).toBeVisible();
    await scan(page, "工单详情-质检面板");

    await page.getByRole("button", { name: "提交质检轮次" }).click();
    await expect(page.locator(".qc-table")).toBeVisible();
    await scan(page, "工单详情-质检录入表单");
  });

  test("配件台账面板", async ({ page }) => {
    await login(page);
    await page.goto("/orders/8200004", { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "配件", exact: true }).click();
    await expect(page.locator(".parts-form")).toBeVisible();
    await scan(page, "工单详情-配件面板");
  });

  test("售后事件面板与创建表单", async ({ page }) => {
    await login(page);
    await page.goto("/orders/8200007", { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "售后" }).click();
    await expect(page.getByRole("heading", { name: "售后事件", exact: true })).toBeVisible();
    await scan(page, "工单详情-售后面板");

    await page.getByRole("button", { name: "新建售后事件" }).click();
    await expect(page.locator(".as-form")).toBeVisible();
    await scan(page, "工单详情-售后创建表单");
  });

  test("附件分区（T-P310）", async ({ page }) => {
    await login(page);
    // 不依赖固定单号：任意一单都有附件分区（空态也要可扫）
    await page.goto("/orders", { waitUntil: "networkidle" });
    const href = await page.locator(".order-link").first().getAttribute("href");
    await page.goto(href!, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "附件" }).click();
    await expect(page.getByRole("heading", { name: "故障证据", exact: true })).toBeVisible();
    await scan(page, "工单详情-附件分区");
  });

  test("交付弹窗（T-P310）", async ({ page }) => {
    await login(page);
    await page.goto("/orders?status=60", { waitUntil: "networkidle" });
    if ((await page.locator(".order-link").count()) === 0) {
      test.info().annotations.push({
        type: "未覆盖",
        description: "库内没有 S60 样本，交付弹窗未扫描（不是通过）"
      });
      return;
    }
    const href = await page.locator(".order-link").first().getAttribute("href");
    await page.goto(href!, { waitUntil: "networkidle" });
    await page.getByRole("button", { name: "交付", exact: true }).click();
    await expect(page.getByRole("heading", { name: "确认交付" })).toBeVisible();
    await scan(page, "工单详情-交付弹窗");
    await page.keyboard.press("Escape");
  });

  test("报告抽屉（iframe 只读快照）", async ({ page }) => {
    await login(page);
    await page.goto("/orders/8200007", { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "质检与报告" }).click();
    await page.getByRole("button", { name: "查看报告" }).click();
    await expect(page.locator("iframe.report-frame")).toBeVisible();
    // sandbox="" 的 iframe 内文档不可访问，axe 注入会挂起；只扫抽屉外壳，内容由
    // ReportSummary 的"文字版要点"承担可读性（T-P312），iframe 本身保持最小权限。
    await scan(page, "工单详情-报告抽屉", ["iframe.report-frame"]);
  });

  test("移动端导航抽屉（390×844）", async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await login(page);
    await expect(page.getByRole("heading", { name: "待处理调度" })).toBeVisible();
    await scan(page, "移动端-运营总览");

    const navToggle = page.getByRole("button", { name: "打开导航", exact: true });
    await expect(navToggle).toBeVisible();
    await navToggle.click();
    await expect(page.locator(".sidebar--open")).toBeVisible();
    await scan(page, "移动端-导航抽屉");
  });
});
