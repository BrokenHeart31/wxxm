#!/usr/bin/env node
/**
 * P6 四轮浏览器验证（`P1-6` 助手预填 / `P2-4` 窄屏溢出 / 设备类型匹配）。
 *
 * 纪律：
 *   · 跑**构建产物**（`vite preview`）而不是 dev server；
 *   · 断言的是页面真实状态（输入框的值、scrollWidth、消息列表条数），不是截图观感；
 *   · 窄屏同时测 390 与 360，并**列出越界的元素**——不允许用 `overflow-x:hidden` 掩盖。
 *
 * 用法：
 *   node scripts/p6r4-browser.mjs
 * 环境变量：
 *   WXXM_E2E_BASE     默认 http://127.0.0.1:5174
 *   WXXM_DEV_PASSWORD 管理员口令（tech01 同口令）
 *   WXXM_ORDER_ID     手机工单 id（默认 11）
 */
import { chromium } from "playwright-core";
import fs from "node:fs";
import path from "node:path";

const BASE = process.env.WXXM_E2E_BASE ?? "http://127.0.0.1:5174";
const PASSWORD = process.env.WXXM_DEV_PASSWORD;
let ORDER_ID = process.env.WXXM_ORDER_ID ?? "";
const OUT_DIR = process.env.WXXM_E2E_OUT ?? path.resolve(process.cwd(), "../_logs/p6r4/browser");
if (!PASSWORD) {
  throw new Error("WXXM_DEV_PASSWORD 未设置");
}
fs.mkdirSync(OUT_DIR, { recursive: true });

const results = [];
function record(name, ok, detail) {
  results.push({ name, ok: Boolean(ok), detail: String(detail).slice(0, 400) });
  console.log(`${ok ? "PASS" : "FAIL"}  ${name}  ${String(detail).slice(0, 180)}`);
}

/**
 * 新建一张手机工单（每次运行都用全新单，避免上一轮遗留的对话/消息把断言搅浑）。
 * 走真实接口，不直接写库。
 */
async function createFreshOrder(deviceOverride) {
  const loginResp = await fetch(`${BASE}/api/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username: "cs01", password: PASSWORD })
  });
  const loginBody = await loginResp.json();
  const token = loginBody?.data?.accessToken;
  if (!token) throw new Error("cs01 登录失败：" + JSON.stringify(loginBody).slice(0, 200));
  const stamp = String(Date.now()).slice(-8);
  const resp = await fetch(`${BASE}/api/orders`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Authorization: "Bearer " + token,
      "Idempotency-Key": "browser-" + stamp
    },
    body: JSON.stringify({
      requestId: "req-browser-" + stamp,
      customer: { name: "浏览器验收客户" + stamp, phone: "136" + stamp.slice(-8) },
      device: {
        brand: deviceOverride?.brand ?? "Apple",
        model: deviceOverride?.model ?? "iPhone 13",
        sn: "SN-BROWSER-" + stamp,
        purchaseDate: "2026-05-01",
        purchaseChannel: "JD",
        warrantyMonths: 12
      },
      faultDesc: "屏幕摔裂，触控局部失灵；电池掉电快。"
    })
  });
  const body = await resp.json();
  if (!resp.ok || body?.code !== 0) throw new Error("建单失败：" + JSON.stringify(body).slice(0, 200));
  return String(body.data.orderId);
}

async function login(page, username) {
  // 清会话：同一个 context 里换账号时，路由守卫会把已登录用户从 /login 弹走
  await page.goto(`${BASE}/`, { waitUntil: "domcontentloaded" });
  await page.evaluate(() => {
    sessionStorage.clear();
    localStorage.clear();
  });
  await page.goto(`${BASE}/login`, { waitUntil: "domcontentloaded" });
  await page.fill("#login-username", username);
  await page.fill("#login-password", PASSWORD);
  await page.click('button[type="submit"]');
  await page.waitForURL((url) => !url.pathname.includes("/login"), { timeout: 20000 });
}

/** 页面级横向溢出测量 + 越界元素清单（真找原因，不用 overflow hidden 掩盖）。 */
async function measureOverflow(page) {
  return page.evaluate(() => {
    const doc = document.documentElement;
    const vw = doc.clientWidth;
    const offenders = [];
    for (const el of Array.from(document.querySelectorAll("body *"))) {
      const r = el.getBoundingClientRect();
      if (r.width === 0 || r.height === 0) continue;
      if (r.right > vw + 1) {
        const style = getComputedStyle(el);
        if (style.position === "fixed") continue;
        offenders.push({
          tag: el.tagName.toLowerCase(),
          cls: (el.className || "").toString().slice(0, 60),
          right: Math.round(r.right),
          width: Math.round(r.width)
        });
      }
      if (offenders.length >= 12) break;
    }
    return { scrollWidth: doc.scrollWidth, clientWidth: vw, offenders };
  });
}

async function run() {
  if (!ORDER_ID) {
    ORDER_ID = await createFreshOrder();
    console.log(`[setup] 新建工单 orderId=${ORDER_ID}`);
  }
  const browser = await chromium.launch({ channel: "msedge" });
  const ctx = await browser.newContext({ viewport: { width: 1280, height: 900 } });
  const page = await ctx.newPage();

  // ---------------------------------------------------------------- 设备图 + 助手预填
  await login(page, "tech01");
  await page.goto(`${BASE}/orders/${ORDER_ID}`, { waitUntil: "networkidle" });
  await page.getByRole("tab", { name: /设备/ }).click();
  await page.waitForSelector(".device-panel", { timeout: 15000 });

  const family = await page.locator(".device-panel__badge").first().textContent();
  record("手机工单匹配到手机结构族", family && family.includes("PHONE"), `badge=${family}`);

  // 点击"显示屏"热点（SVG 内 role=button）
  await page.locator('[role="button"][aria-label*="显示屏"]').first().click();
  await page.waitForTimeout(200);
  const afterDisplay = await page.locator(".component h3").allTextContents();
  record("点击显示屏 → 侧栏出现部件详情", afterDisplay.some((t) => t.includes("显示屏")), afterDisplay.join(","));

  // 切到内部视图点电池
  await page.getByRole("tab", { name: /内部结构/ }).click();
  await page.waitForTimeout(200);
  await page.locator('[role="button"][aria-label*="电池"]').first().click();
  await page.waitForTimeout(200);
  const components = await page.locator(".component h3").allTextContents();
  record("点击电池 → 两个部件都被记录", components.length >= 2, components.join(","));

  // 打开智能助手 → 检查预填（#chat-question）
  await page.getByRole("button", { name: "打开智能助手" }).click();
  await page.waitForSelector("#chat-question", { timeout: 15000 });
  const seeded = await page.inputValue("#chat-question");
  record("打开智能助手后输入框已预填所选部件",
    seeded.includes("显示屏") && seeded.includes("电池") && seeded.includes("iPhone 13"),
    `value=${seeded.slice(0, 120)}`);

  // 未自动发送：用的是**全新工单**（无历史对话），所以判据是"消息数始终为 0"。
  const beforeIdle = await page.locator(".chat__messages > *").count();
  await page.waitForTimeout(1800);
  const afterIdle = await page.locator(".chat__messages > *").count();
  record("预填不自动发送（全新工单：消息数保持 0）", beforeIdle === 0 && afterIdle === 0,
    `messages ${beforeIdle} -> ${afterIdle}`);

  // 技师可编辑
  const edited = `${seeded}（技师补充：先断电再拆屏）`;
  await page.fill("#chat-question", edited);
  const afterEdit = await page.inputValue("#chat-question");
  record("预填内容可编辑", afterEdit.includes("技师补充"), `value=${afterEdit.slice(-30)}`);

  // 手动发送 → 走真实检索（fake provider）
  const sendBtn = page.getByRole("button", { name: /发送/ }).first();
  if (await sendBtn.count()) {
    const before = await page.locator(".chat__messages > *").count();
    await sendBtn.click();
    await page.waitForTimeout(3000);
    const after = await page.locator(".chat__messages > *").count();
    record("手动发送后产生对话消息", after > before, `before=${before} after=${after}`);
  } else {
    record("手动发送按钮存在", false, "未找到发送按钮");
  }
  await page.screenshot({ path: path.join(OUT_DIR, "assist-seed.png"), fullPage: false });

  // ---------------------------------------------------------------- 窄屏 390 / 360
  for (const width of [390, 360]) {
    await page.setViewportSize({ width, height: 844 });
    await page.goto(`${BASE}/orders/${ORDER_ID}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: /设备/ }).click();
    await page.waitForSelector(".device-panel", { timeout: 15000 });
    await page.waitForTimeout(300);
    const m = await measureOverflow(page);
    record(`${width}px 工单详情无横向溢出`, m.scrollWidth <= m.clientWidth + 1,
      `scrollWidth=${m.scrollWidth} clientWidth=${m.clientWidth} offenders=${JSON.stringify(m.offenders)}`);
    await page.screenshot({ path: path.join(OUT_DIR, `order-${width}.png`), fullPage: false });

    // 选中部件后列表可用（不挤压主图）
    await page.locator('[role="button"][aria-label*="显示屏"]').first().click();
    await page.waitForTimeout(200);
    const m2 = await measureOverflow(page);
    record(`${width}px 选中部件后仍无溢出`, m2.scrollWidth <= m2.clientWidth + 1,
      `scrollWidth=${m2.scrollWidth} clientWidth=${m2.clientWidth} offenders=${JSON.stringify(m2.offenders)}`);
    await page.screenshot({ path: path.join(OUT_DIR, `order-${width}-selected.png`), fullPage: false });
  }

  // ---------------------------------------------------------------- 未支持设备（端到端）
  // 建一张 iPad 单：品牌是 Apple（同时覆盖手机族与笔记本族），若不先判类型就会
  // 被品牌兜底成手机图——这正是 P1-5。这里断言页面走"暂无结构图"分支。
  const ipadOrder = await createFreshOrder({ brand: "Apple", model: "iPad Pro 12.9" });
  const watchOrder = await createFreshOrder({ brand: "Apple", model: "Watch Series 9" });
  await page.setViewportSize({ width: 1280, height: 900 });
  for (const [label, orderId] of [["iPad", ipadOrder], ["Apple Watch", watchOrder]]) {
    await page.goto(`${BASE}/orders/${orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: /设备结构/ }).click();
    await page.waitForSelector(".device-panel", { timeout: 15000 });
    const unsupported = await page.locator(".device-panel__unsupported").count();
    const badge = await page.locator(".device-panel__badge").count();
    const text = await page.locator(".device-panel").innerText();
    record(`${label} 不误匹配为手机图（显示暂无结构图）`,
      unsupported === 1 && badge === 0 && text.includes("暂无结构图"),
      `unsupported=${unsupported} badge=${badge} text=${text.slice(0, 80).replace(/\n/g, " | ")}`);
  }
  // 笔记本仍应正确匹配
  const laptopOrder = await createFreshOrder({ brand: "Lenovo", model: "ThinkPad X1 Carbon" });
  await page.goto(`${BASE}/orders/${laptopOrder}`, { waitUntil: "networkidle" });
  await page.getByRole("tab", { name: /设备结构/ }).click();
  await page.waitForSelector(".device-panel", { timeout: 15000 });
  const laptopBadge = await page.locator(".device-panel__badge").first().textContent();
  record("笔记本工单匹配到笔记本结构族", laptopBadge?.includes("LAPTOP"), `badge=${laptopBadge}`);

  // 未支持设备不应渲染任何可交互热点
  await page.goto(`${BASE}/orders/${ipadOrder}`, { waitUntil: "networkidle" });
  await page.getByRole("tab", { name: /设备结构/ }).click();
  await page.waitForSelector(".device-panel", { timeout: 15000 });
  const hotspots = await page.locator('.device-panel [role="button"][aria-label]').count();
  record("未支持设备不显示可交互热点", hotspots === 0, `hotspots=${hotspots}`);

  // ---------------------------------------------------------------- 管理页窄屏
  await login(page, "admin");
  for (const [name, route] of [["员工", "/admin/users"], ["审计", "/admin/audit"], ["系统", "/admin/system"]]) {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(`${BASE}${route}`, { waitUntil: "networkidle" });
    await page.waitForTimeout(400);
    const m = await measureOverflow(page);
    record(`390px 管理页「${name}」页面无横向溢出`, m.scrollWidth <= m.clientWidth + 1,
      `scrollWidth=${m.scrollWidth} clientWidth=${m.clientWidth} offenders=${JSON.stringify(m.offenders)}`);
    await page.screenshot({ path: path.join(OUT_DIR, `admin-${name}-390.png`), fullPage: false });
  }

  await browser.close();
  const failed = results.filter((r) => !r.ok);
  fs.writeFileSync(path.join(OUT_DIR, "result.json"), JSON.stringify({ results }, null, 2), "utf-8");
  console.log(`\n合计 ${results.length} 项，失败 ${failed.length} 项。证据：${OUT_DIR}`);
  process.exit(failed.length ? 1 : 0);
}

run().catch((err) => {
  console.error(err);
  process.exit(2);
});
