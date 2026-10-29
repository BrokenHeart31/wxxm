import { defineConfig } from "@playwright/test";

/**
 * 浏览器端验收配置（`T-P303`）。
 *
 * <p>三条纪律：
 * <ol>
 *   <li>**不自动起服务**：后端与前端由调用方显式启动（`scripts/e2e-up.sh` 会打印步骤），
 *       因为 `wxxm_test` 与集成测试/演示数据共用，必须由人控制独占窗口（`R36`）；</li>
 *   <li>**串行执行**（`workers: 1`）：写操作会改库，并行会互相干扰，且无法判断"这条断言失败是不是别人改的"；</li>
 *   <li>**失败留证**：`trace`/`screenshot` 只在失败时保留，避免成功路径产生大量产物。</li>
 * </ol>
 *
 * <p>浏览器用系统 Edge（`channel: 'msedge'`），不下载 Playwright 自带 Chromium
 * （`PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1` 安装），与本机既有截图脚本保持一致。
 */
export default defineConfig({
  testDir: "./e2e",
  // 全局前置：把演示库的配件库存重置到种子基线（E2E 可重复的前提，见文件内注释）
  globalSetup: "./e2e/global-setup.ts",
  // 全局前置：把演示库的配件库存重置到种子基线（E2E 可重复的前提，见文件内注释）
  globalSetup: "./e2e/global-setup.ts",
  timeout: 90_000,
  expect: { timeout: 10_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  forbidOnly: true,
  reporter: [
    ["list"],
    ["html", { outputFolder: "e2e-report", open: "never" }]
  ],
  use: {
    baseURL: process.env.WXXM_WEB_URL ?? "http://127.0.0.1:5174",
    channel: "msedge",
    viewport: { width: 1440, height: 900 },
    locale: "zh-CN",
    timezoneId: "Asia/Shanghai",
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
    actionTimeout: 15_000,
    navigationTimeout: 30_000
  }
});
