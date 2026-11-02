#!/usr/bin/env node
/**
 * P3 视觉验收截图（Playwright Core + 本机 Edge/Chrome）。
 *
 * 前置（本机）：
 *   1) 后端：java -jar backend/target/wxxm-backend-*.jar --spring.profiles.active=dev
 *      （WXXM_DEV_PROVISION_ENABLED=true、WXXM_DEV_USERS=admin、WXXM_DEV_PASSWORD 已置备）
 *   2) 前端：pnpm run dev（127.0.0.1:5174，/api 反代 8081）
 *   3) 演示数据：bash scripts/reset-demo.sh
 *
 * 运行：WXXM_DEV_PASSWORD=*** pnpm run screenshots
 * 产物：docs/test/screenshots/*.png（1440×900 / 1024×768 / 390×844）
 *
 * 纪律：截图来自真实 API + 真实登录；不注入假数据、不跳过鉴权。
 */
import { chromium } from "playwright-core";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const OUT_DIR = path.resolve(__dirname, "../../docs/test/screenshots");
const BASE = process.env.WXXM_WEB_URL ?? "http://127.0.0.1:5174";
const PASSWORD = process.env.WXXM_DEV_PASSWORD;
const EXECUTABLE =
  process.env.WXXM_BROWSER ??
  "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe";

if (!PASSWORD) {
  console.error("[screenshots] 缺少 WXXM_DEV_PASSWORD（只从环境变量读取）");
  process.exit(2);
}

const errors = [];

async function main() {
  await mkdir(OUT_DIR, { recursive: true });
  const browser = await chromium.launch({ executablePath: EXECUTABLE, headless: true });
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 }, locale: "zh-CN" });
  const page = await context.newPage();
  // 首次加载（预览服务刚起来、chunk 未预热）偶发超过默认 30s；统一放宽，避免把"慢"误报成"坏"
  page.setDefaultTimeout(30_000);
  page.setDefaultNavigationTimeout(45_000);
  page.on("pageerror", (error) => errors.push(`pageerror: ${error.message}`));
  page.on("console", (message) => {
    if (message.type() === "error") errors.push(`console: ${message.text()}`);
  });

  async function shot(name, options = {}) {
    await page.screenshot({ path: path.join(OUT_DIR, name), fullPage: false, ...options });
    console.log(`[screenshots] ${name} @ ${page.viewportSize()?.width}x${page.viewportSize()?.height} ${page.url()}`);
  }

  // 1. 登录页
  await page.goto(`${BASE}/login`, { waitUntil: "networkidle" });
  await page.getByRole("heading", { name: "登录工作台" }).waitFor();
  await shot("login-1440x900.png");

  // 2. 真实登录
  await page.locator("#login-username").fill("admin");
  await page.locator("#login-password").fill(PASSWORD);
  await Promise.all([page.waitForURL(`${BASE}/`), page.locator("button[type=submit]").click()]);
  await page.getByRole("heading", { name: "运营总览" }).waitFor();
  await page.getByText("工单状态分布").waitFor();
  await page.waitForTimeout(5500); // 等登录 toast 自动消失，截图只保留页面本身
  await shot("dashboard-1440x900.png");

  // 3. 工单列表
  await page.goto(`${BASE}/orders`, { waitUntil: "networkidle" });
  await page.locator(".order-link").first().waitFor();
  await shot("orders-1440x900.png");

  // 4. 空状态（真实筛选，不伪造）
  await page.goto(`${BASE}/orders?orderNo=NO-SUCH-ORDER`, { waitUntil: "networkidle" });
  await page.getByText("没有匹配的工单").waitFor();
  await shot("orders-empty-1440x900.png");

  // 5. 工单详情（S40 维修中，含报价/诊断/动作）
  await page.goto(`${BASE}/orders/8200004`, { waitUntil: "networkidle" });
  await page.getByText("DM20261021000004").first().waitFor();
  await page.getByText("报价摘要").waitFor();
  await shot("order-detail-1440x900.png");
  await shot("order-detail-full-1440x900.png", { fullPage: true });

  // 6. 时间线
  await page.getByRole("tab", { name: "时间线" }).click();
  await page.getByText("操作时间线").waitFor();
  await shot("order-timeline-1440x900.png");

  // 6b. 写操作：报价面板（8200003 = S30 且有 SENT 版本 -> 可确认/拒绝）
  await page.goto(`${BASE}/orders/8200003`, { waitUntil: "networkidle" });
  await page.getByRole("tab", { name: "报价", exact: true }).click();
  await page.getByRole("heading", { name: "报价操作" }).waitFor();
  await shot("order-quote-writer-1440x900.png");

  // 6b-2. 报价草稿表单展开（真实端点，不是示意图）
  await page.getByRole("button", { name: /新建报价|修改草稿|重新报价/ }).first().click();
  await page.locator(".draft-form").waitFor();
  await shot("order-quote-form-1440x900.png");

  // 6c. 写操作：配件台账（S40 维修中；预留/消耗/退回/释放四条动作）
  await page.goto(`${BASE}/orders/8200004`, { waitUntil: "networkidle" });
  await page.getByRole("tab", { name: "配件", exact: true }).click();
  await page.getByRole("heading", { name: "配件台账" }).waitFor();
  await page.locator(".parts-form").waitFor();   // 等配件列表真实加载完，不拍骨架屏
  await shot("order-parts-panel-1440x900.png");

  // 6d. 写操作：质检提交（S50，展开表单）
  await page.goto(`${BASE}/orders/8200005`, { waitUntil: "networkidle" });
  await page.getByRole("tab", { name: "质检与报告" }).click();
  await page.getByRole("button", { name: "提交质检轮次" }).click();
  await page.locator(".qc-table").waitFor();
  await shot("order-qc-panel-1440x900.png");

  // 6e. 写操作：售后事件（S70 已交付，可开事件）
  await page.goto(`${BASE}/orders/8200007`, { waitUntil: "networkidle" });
  await page.getByRole("tab", { name: "售后" }).click();
  await page.getByRole("heading", { name: "售后事件" }).waitFor();
  await page.locator(".as-list, .empty").first().waitFor();
  await shot("order-aftersales-1440x900.png");

  // 7. 报告快照（已交付单的草稿报告）
  await page.goto(`${BASE}/orders/8200007`, { waitUntil: "networkidle" });
  await page.getByRole("tab", { name: "质检与报告" }).click();
  await page.getByRole("button", { name: "查看报告" }).click();
  await page.locator("iframe.report-frame").waitFor();
  await page.waitForTimeout(800);
  await shot("order-report-drawer-1440x900.png");
  await page.keyboard.press("Escape");

  // 8. 配件库存
  await page.goto(`${BASE}/parts`, { waitUntil: "networkidle" });
  await page.locator(".table-card tbody tr").first().waitFor();
  await shot("parts-1440x900.png");

  // 9. 平板
  await page.setViewportSize({ width: 1024, height: 768 });
  await page.goto(`${BASE}/`, { waitUntil: "networkidle" });
  await page.getByRole("heading", { name: "运营总览" }).waitFor();
  await shot("dashboard-1024x768.png");
  await page.goto(`${BASE}/orders`, { waitUntil: "networkidle" });
  await page.locator(".order-link").first().waitFor();
  await shot("orders-1024x768.png");
  await page.goto(`${BASE}/orders/8200004`, { waitUntil: "networkidle" });
  await page.getByText("报价摘要").waitFor();
  await shot("order-detail-1024x768.png");

  // 10. 移动宽度（导航折叠、表格横向滚动）
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(`${BASE}/`, { waitUntil: "networkidle" });
  await page.getByRole("heading", { name: "运营总览" }).waitFor();
  await shot("dashboard-390x844.png");

  // 11. 附件分区（T-P310）：真实列表 + 上传入口
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${BASE}/orders/8200004`, { waitUntil: "networkidle" });
  await page.getByRole("tab", { name: "附件" }).click();
  await page.getByRole("heading", { name: "故障证据", exact: true }).waitFor();
  await shot("order-attachments-1440x900.png");

  // 12. 交付弹窗（T-P310）：从 S60 样本进入，截图只拍弹窗本身
  await page.goto(`${BASE}/orders?status=60`, { waitUntil: "networkidle" });
  const deliverLink = page.locator(".order-link").first();
  if ((await deliverLink.count()) > 0) {
    await page.goto(`${BASE}${await deliverLink.getAttribute("href")}`, { waitUntil: "networkidle" });
    await page.getByRole("button", { name: "交付", exact: true }).click();
    await page.getByRole("heading", { name: "确认交付" }).waitFor();
    await shot("order-deliver-dialog-1440x900.png");
    await page.keyboard.press("Escape");
  } else {
    console.warn("[screenshots] 无 S60 样本，跳过交付弹窗截图（不伪造）");
  }

  // 13. 大屏 1920×1080：总览 / 列表 / 详情
  await page.setViewportSize({ width: 1920, height: 1080 });
  await page.goto(`${BASE}/`, { waitUntil: "networkidle" });
  await page.getByRole("heading", { name: "运营总览" }).waitFor();
  await shot("dashboard-1920x1080.png");
  await page.goto(`${BASE}/orders`, { waitUntil: "networkidle" });
  await page.locator(".order-link").first().waitFor();
  await shot("orders-1920x1080.png");
  await page.goto(`${BASE}/orders/8200004`, { waitUntil: "networkidle" });
  await page.getByText("报价摘要").waitFor();
  await shot("order-detail-1920x1080.png");

  // 14. 登录页 1920×1080（新上下文：避免已登录态被路由重定向）
  const altoContext = await browser.newContext({ viewport: { width: 1920, height: 1080 }, locale: "zh-CN" });
  const altoPage = await altoContext.newPage();
  await altoPage.goto(`${BASE}/login`, { waitUntil: "networkidle" });
  await altoPage.getByRole("heading", { name: "登录工作台" }).waitFor();
  await altoPage.screenshot({ path: path.join(OUT_DIR, "login-1920x1080.png"), fullPage: false });
  console.log("[screenshots] login-1920x1080.png @ 1920x1080");
  await altoContext.close();

  // 15. 移动宽度下的工单详情与附件（390×844）
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(`${BASE}/orders/8200004`, { waitUntil: "networkidle" });
  await page.getByText("报价摘要").waitFor();
  await shot("order-detail-390x844.png");
  await page.getByRole("tab", { name: "附件" }).click();
  await page.getByRole("heading", { name: "故障证据", exact: true }).waitFor();
  await shot("order-attachments-390x844.png");

  await browser.close();

  if (errors.length > 0) {
    console.error("[screenshots] 浏览器错误：");
    for (const error of errors) console.error(" -", error);
    process.exit(1);
  }
  console.log("[screenshots] OK：截图完成，无 pageerror / console.error");
}

main().catch((error) => {
  console.error("[screenshots] FAILED:", error);
  process.exit(1);
});