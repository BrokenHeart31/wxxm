/**
 * UI 截图工具（本轮 UI 重构专用，不参与业务构建）。
 *
 * 用法：
 *   node scripts/ui-shot.mjs --out run-artifacts/ui/before --width 1440 --height 900
 *   node scripts/ui-shot.mjs --out run-artifacts/ui/after --all
 *
 * 约定：
 * - 登录走真实 /api/auth/login（不 mock），令牌写入 sessionStorage 后加载页面；
 * - 使用系统 Edge（与 e2e 配置一致），不额外下载浏览器；
 * - 只截图，不改数据；每个页面等"网络空闲 + 一帧"后拍。
 */
import { chromium } from "playwright-core";
import { mkdir } from "node:fs/promises";
import path from "node:path";

const args = process.argv.slice(2);
function arg(name, fallback) {
  const i = args.indexOf(`--${name}`);
  return i >= 0 ? args[i + 1] : fallback;
}
const BASE = arg("base", process.env.WXXM_WEB_URL ?? "http://127.0.0.1:5174");
const API = arg("api", "http://127.0.0.1:8081");
const OUT = arg("out", "run-artifacts/ui/latest");
const WIDTH = Number(arg("width", "1440"));
const HEIGHT = Number(arg("height", "900"));
const ALL = args.includes("--all");
const ONLY = arg("only", "");

const USER = process.env.WXXM_SHOT_USER ?? "admin";
const PASS = process.env.WXXM_SHOT_PASSWORD ?? "DevPass#2026_Local";

const login = await fetch(`${API}/api/auth/login`, {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify({ username: USER, password: PASS })
}).then((r) => r.json());

if (login.code !== 0) {
  console.error("登录失败：", login);
  process.exit(1);
}

const { accessToken, refreshToken } = login.data;

/** 取一个真实工单 ID（详情页截图用，禁止写死演示数据之外的假 ID）。 */
let orderId = null;
try {
  const page = await fetch(`${API}/api/orders?current=1&size=1`, {
    headers: { Authorization: `Bearer ${accessToken}` }
  }).then((r) => r.json());
  orderId = page?.data?.records?.[0]?.orderId ?? null;
} catch {
  orderId = null;
}

const routes = [
  { name: "login", path: "/login", auth: false },
  { name: "dashboard", path: "/" },
  { name: "orders", path: "/orders" },
  { name: "order-detail", path: orderId ? `/orders/${orderId}` : null },
  { name: "parts", path: "/parts" },
  { name: "customers", path: "/customers" },
  { name: "devices", path: "/devices" },
  { name: "knowledge", path: "/knowledge" },
  { name: "assistant-stats", path: "/assistant-stats" },
  { name: "system-overview", path: "/system" },
  { name: "system-users", path: "/system/users" },
  { name: "system-roles", path: "/system/roles" },
  { name: "system-branches", path: "/system/branches" },
  { name: "system-audit", path: "/system/audit" },
  { name: "system-config", path: "/system/config" }
].filter((r) => r.path && (!ONLY || r.name === ONLY));

await mkdir(OUT, { recursive: true });

const browser = await chromium.launch({ channel: "msedge", headless: true });
const context = await browser.newContext({
  viewport: { width: WIDTH, height: HEIGHT },
  deviceScaleFactor: 1,
  reducedMotion: "no-preference"
});
await context.addInitScript(
  ([access, refresh]) => {
    try {
      if (!sessionStorage.getItem("wxxm.access_token")) {
        sessionStorage.setItem("wxxm.access_token", access);
        sessionStorage.setItem("wxxm.refresh_token", refresh);
      }
    } catch {
      /* ignore */
    }
  },
  [accessToken, refreshToken]
);

const page = await context.newPage();
const failures = [];

/** Vite 的 HMR 长连接会让 networkidle 永不触发：等 DOM + 固定沉降帧。 */
async function visit(target, url) {
  await target.goto(`${BASE}${url}`, { waitUntil: "domcontentloaded", timeout: 30000 });
  await target.waitForSelector("#main-content, .login, #app", { timeout: 15000 }).catch(() => {});
  // 等数据到位（骨架消失）再滚动：否则区块还没挂载，滚动揭示不会被触发，fullPage 会出现空白
  await target.waitForTimeout(2200);
  // 先滚到底再回顶：让滚动揭示的内容进入终态，fullPage 截图才不是空白
  await target.evaluate(async () => {
    // 平滑滚动会让自动化滚动"追不上"，先关掉；否则揭示不会触发
    document.documentElement.style.scrollBehavior = "auto";
    const el = document.scrollingElement ?? document.documentElement;
    const step = Math.max(240, window.innerHeight * 0.75);
    for (let y = 0; y < el.scrollHeight; y += step) {
      window.scrollTo(0, y);
      await new Promise((resolve) => setTimeout(resolve, 120));
    }
    window.scrollTo(0, 0);
    // 截图取"终态"：直接标记已揭示，避免首屏外的区块因未进入视口而空白
    document.querySelectorAll("[data-reveal]").forEach((node) => node.classList.add("is-revealed"));
  });
  await target.waitForTimeout(ALL ? 1000 : 700);
}

for (const route of routes.filter((r) => r.auth !== false)) {
  await visit(page, route.path);
  const file = path.join(OUT, `${route.name}-${WIDTH}x${HEIGHT}.png`);
  await page.screenshot({ path: file, fullPage: !args.includes("--viewport-only") });
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  if (overflow > 1) {
    failures.push(`${route.name}: 横向溢出 ${overflow}px`);
  }
  console.log(`[shot] ${route.name} -> ${file}${overflow > 1 ? `  ⚠ overflow ${overflow}px` : ""}`);
}

const loginRoute = routes.find((r) => r.auth === false);
if (loginRoute) {
  const anon = await browser.newContext({ viewport: { width: WIDTH, height: HEIGHT }, deviceScaleFactor: 1 });
  const anonPage = await anon.newPage();
  await visit(anonPage, loginRoute.path);
  const file = path.join(OUT, `${loginRoute.name}-${WIDTH}x${HEIGHT}.png`);
  await anonPage.screenshot({ path: file, fullPage: !args.includes("--viewport-only") });
  const overflow = await anonPage.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  if (overflow > 1) {
    failures.push(`${loginRoute.name}: 横向溢出 ${overflow}px`);
  }
  console.log(`[shot] ${loginRoute.name} -> ${file}${overflow > 1 ? `  ⚠ overflow ${overflow}px` : ""}`);
  await anon.close();
}

await browser.close();
if (failures.length) {
  console.error("检查未通过：\n" + failures.join("\n"));
  process.exitCode = 2;
}
