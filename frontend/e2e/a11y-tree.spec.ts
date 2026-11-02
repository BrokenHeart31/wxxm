import { test, expect, type Page } from "@playwright/test";
import { mkdirSync, writeFileSync } from "node:fs";
import path from "node:path";
import { loginAs } from "./support";

/**
 * 可访问性**树**走查（`T-P303` / `T-P312`）。
 *
 * <p><b>这不是读屏实测</b>。本环境没有可用的读屏器（见 `docs/test/2026-11-02-p3-round2.md §3`）：
 * NVDA 未安装且无外网，讲述人可启动但无法捕获其朗读文本（`Speech-TTS` ETW 只产生轨迹头）。
 * 本文件做的是**读屏器所消费的那棵树**的可核对检查：角色、可访问名、状态、live region、对话框焦点。
 * 它能证明"读屏器有东西可读、名字是对的"，**不能**证明"读起来是否顺畅"。
 *
 * <p>产物：`docs/test/a11y/ax-tree/<screen>.yml`（Playwright 的 ARIA 快照，逐屏可复查）。
 */
const OUT_DIR = path.resolve(process.cwd(), "../docs/test/a11y/ax-tree");

async function dump(page: Page, name: string): Promise<string> {
  const snapshot = await page.locator("body").ariaSnapshot();
  mkdirSync(OUT_DIR, { recursive: true });
  writeFileSync(path.join(OUT_DIR, `${name}.yml`), snapshot, "utf8");
  return snapshot;
}

test.describe("可访问性树与动态反馈", () => {
  test("登录页：主地标 / 字段命名 / 错误用 alert 关联", async ({ page }) => {
    await page.goto("/login", { waitUntil: "networkidle" });
    // 主地标：读屏器的"跳转主内容"依赖它
    await expect(page.locator("main#main-content")).toHaveCount(1);
    await expect(page.getByRole("heading", { level: 1 })).toHaveText(/让每一台设备的维修与质保都可追溯/);

    const tree = await dump(page, "01-login");
    expect(tree).toContain("textbox");
    expect(tree).toContain("账号");
    expect(tree).toContain("口令");

    // 失败路径：错误必须以 role=alert 出现（读屏器会立即播报），且输入框名字仍可定位
    await page.locator("#login-username").fill("admin");
    await page.locator("#login-password").fill("definitely-wrong-password");
    await page.locator("button[type=submit]").click();
    const alert = page.getByRole("alert");
    await expect(alert).toBeVisible({ timeout: 15_000 });
    await expect(alert).not.toBeEmpty();
    await dump(page, "02-login-error");
  });

  test("运营总览：标题层级 / 调度区有名字 / 指标可读", async ({ page }) => {
    await loginAs(page, "manager");
    await expect(page.getByRole("heading", { level: 1 })).toHaveText("运营总览");
    await expect(page.getByRole("heading", { name: "待处理调度" })).toBeVisible();
    const tree = await dump(page, "03-dashboard");
    expect(tree).toContain("待处理调度");
    // 每个调度列都是带标题的 article，读屏器可按"区域/文章"跳转
    expect(tree.toLowerCase()).toContain("article");
    // 指标：数值与标签同在一处，不需要靠颜色区分
    expect(tree).toContain("待处理");
  });

  test("工单列表：状态带文字、筛选控件有名字", async ({ page }) => {
    await loginAs(page, "manager");
    await page.goto("/orders", { waitUntil: "networkidle" });
    await expect(page.getByRole("columnheader", { name: "工单号" })).toBeVisible();
    const tree = await dump(page, "04-orders");
    // 状态徽标必须有文字（不只靠颜色）
    expect(tree).toMatch(/已受理|诊断中|待客户确认|维修中|待质检|待交付|已交付|已取消/);
    // 筛选组有名字
    await expect(page.getByRole("group", { name: "按状态筛选" })).toBeVisible();
  });

  test("工单详情：标题来自设备、分区标签可枚举、时间线可读", async ({ page }) => {
    await loginAs(page, "manager");
    await page.goto("/orders?status=40", { waitUntil: "networkidle" });
    const href = await page.locator(".order-link").first().getAttribute("href");
    await page.goto(href!, { waitUntil: "networkidle" });
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    await expect(page.getByRole("tablist", { name: "工单信息分区" })).toBeVisible();
    await dump(page, "05-order-detail");

    await page.getByRole("tab", { name: "时间线" }).click();
    const tree = await dump(page, "06-order-timeline");
    expect(tree).toContain("操作时间线");
    // 操作人必须是可读主体，且**不得**暴露 STAFF: 原始标识（T-P315 / ADR-0065）
    // 有当前姓名时渲染为「姓名 (#id)」，查不到姓名时回退「员工 #id」——两种都必须可读
    expect(tree).not.toContain("STAFF:");
    expect(tree).toMatch(/员工 #\d+|\S+ \(#\d+\)/);
  });

  test("附件分区：上传状态是 live region，失败是 alert", async ({ page }) => {
    await loginAs(page, "manager");
    await page.goto("/orders?status=40", { waitUntil: "networkidle" });
    const href = await page.locator(".order-link").first().getAttribute("href");
    await page.goto(href!, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "附件" }).click();

    const panel = page.locator("section.att").first();
    // 上传中/成功用 role=status + aria-live，读屏器会播报进度而不是静默
    const status = panel.locator('[role="status"]');
    await expect(panel.locator("input[type=file]")).toHaveAttribute("aria-label", /选择要上传的附件/);

    await panel.locator('input[type="file"]').setInputFiles({
      name: "a11y-证据.png",
      mimeType: "image/png",
      buffer: Buffer.from(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
        "base64"
      )
    });
    await expect(status).toContainText("上传成功", { timeout: 20_000 });
    await expect(status).toHaveAttribute("aria-live", "polite");
    await dump(page, "07-order-attachments");
  });

  test("交付弹窗：焦点进入、aria-modal、Esc 归还", async ({ page }) => {
    await loginAs(page, "manager");

    // 交付弹窗需要 S60 样本；没有就如实跳过（不伪造）
    await page.goto("/orders?status=60", { waitUntil: "networkidle" });
    if ((await page.locator(".order-link").count()) === 0) {
      test.info().annotations.push({ type: "未覆盖", description: "库内无 S60 样本，交付弹窗未做树走查" });
    } else {
      await page.goto((await page.locator(".order-link").first().getAttribute("href"))!, { waitUntil: "networkidle" });
      await page.getByRole("button", { name: "交付", exact: true }).click();
      const dialog = page.getByRole("dialog");
      await expect(dialog).toHaveAttribute("aria-modal", "true");
      await expect(dialog).toHaveAccessibleName("确认交付");
      await expect
        .poll(() => page.evaluate(() => !!document.activeElement?.closest('[role="dialog"]')))
        .toBe(true);
      await dump(page, "08-deliver-dialog");
      await page.keyboard.press("Escape");
      await expect(dialog).toBeHidden();
      await expect
        .poll(() => page.evaluate(() => !!document.activeElement?.closest('[role="dialog"]')))
        .toBe(false);
    }
  });

  test("报告抽屉：文字版要点可读、iframe 有可访问名", async ({ page }) => {
    await loginAs(page, "manager");
    await page.goto("/orders?status=70", { waitUntil: "networkidle" });
    if ((await page.locator(".order-link").count()) === 0) {
      test.info().annotations.push({ type: "未覆盖", description: "库内无 S70 样本，报告抽屉未做树走查" });
      return;
    }
    await page.goto((await page.locator(".order-link").first().getAttribute("href"))!, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "质检与报告" }).click();
    if ((await page.getByRole("button", { name: "查看报告" }).count()) === 0) {
      test.info().annotations.push({ type: "未覆盖", description: "该单无报告版本" });
      return;
    }
    await page.getByRole("button", { name: "查看报告" }).click();
    const frame = page.locator("iframe.report-frame");
    await expect(frame).toHaveAttribute("title", /维修报告快照/);
    // 文字版要点：读屏器不进沙箱也能读到同样的关键信息
    await expect(page.getByRole("heading", { name: "报告要点（文字版）" })).toBeVisible();
    await dump(page, "09-report-drawer");
  });

  test("收起侧栏：隐藏文字不留在可访问树上，链接仍有名字", async ({ page }) => {
    await loginAs(page, "manager");
    await page.getByRole("button", { name: "收起导航" }).click();
    const links = page.locator("nav[aria-label='主导航'] a.nav__link");
    const count = await links.count();
    expect(count).toBeGreaterThan(0);
    for (let index = 0; index < count; index += 1) {
      await expect(links.nth(index)).toHaveAttribute("aria-label", /.+/);
    }
    const tree = await dump(page, "10-sidebar-collapsed");
    // 收起态不应把整段标签文字继续暴露（否则读屏会读两遍）
    expect(tree).not.toContain("售后维修 · 质保追溯");
  });
});
