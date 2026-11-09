/**
 * 3D 设备面板验证脚本（本轮专用）。
 *
 * 验证链路：登录 → 工单详情 → 设备分区 → WebGL 画布出现 → 选部件 → 拆解 → 隔离。
 * 失败时打印浏览器控制台错误，便于定位（不是只截图看运气）。
 */
import { chromium } from "playwright-core";
import { mkdir } from "node:fs/promises";
import path from "node:path";

const BASE = process.env.WXXM_WEB_URL ?? "http://127.0.0.1:5174";
const API = "http://127.0.0.1:8081";
const OUT = process.argv[2] ?? "run-artifacts/ui/3d";
await mkdir(OUT, { recursive: true });

const login = await fetch(`${API}/api/auth/login`, {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify({ username: "admin", password: "DevPass#2026_Local" })
}).then((r) => r.json());

const orders = await fetch(`${API}/api/orders?current=1&size=1`, {
  headers: { Authorization: `Bearer ${login.data.accessToken}` }
}).then((r) => r.json());
const orderId = orders.data.records[0].orderId;

const browser = await chromium.launch({ channel: "msedge", headless: true });
const context = await browser.newContext({ viewport: { width: 1440, height: 960 }, deviceScaleFactor: 1 });
await context.addInitScript(
  ([access, refresh]) => {
    sessionStorage.setItem("wxxm.access_token", access);
    sessionStorage.setItem("wxxm.refresh_token", refresh);
  },
  [login.data.accessToken, login.data.refreshToken]
);

const page = await context.newPage();
const errors = [];
page.on("console", (msg) => {
  if (msg.type() === "error") {
    errors.push(msg.text());
  }
});
page.on("pageerror", (error) => errors.push(String(error)));

await page.goto(`${BASE}/orders/${orderId}`, { waitUntil: "domcontentloaded" });
await page.waitForSelector("#main-content");
await page.getByRole("tab", { name: "设备结构", exact: true }).click();
await page.waitForTimeout(600);

const canvas = page.locator(".viewer canvas");
await canvas.waitFor({ state: "visible", timeout: 20000 });
await page.waitForTimeout(2200);
await page.screenshot({ path: path.join(OUT, "device-3d-default.png"), fullPage: false });
await page.locator(".stage").screenshot({ path: path.join(OUT, "stage-default.png") });

// 选第一个部件（屏幕总成）
await page.locator(".parts__pick").first().click();
await page.waitForTimeout(900);
await page.screenshot({ path: path.join(OUT, "device-3d-selected.png"), fullPage: false });

// 拆解
const slider = page.locator("#explode-range");
await slider.fill("100");
await page.waitForTimeout(1400);
await page.screenshot({ path: path.join(OUT, "device-3d-exploded.png"), fullPage: false });

// 隔离
await page.getByRole("button", { name: "隔离选中部件" }).click();
await page.waitForTimeout(800);
await page.screenshot({ path: path.join(OUT, "device-3d-isolated.png"), fullPage: false });

// 切换手机
await page.getByRole("button", { name: "手机", exact: true }).click();
await page.waitForTimeout(1600);
await page.screenshot({ path: path.join(OUT, "device-3d-phone.png"), fullPage: false });

const info = await page.evaluate(() => ({
  canvasCount: document.querySelectorAll(".viewer canvas").length,
  selected: document.querySelector(".info h3")?.textContent?.trim() ?? null,
  explode: document.querySelector("#explode-range")?.value ?? null,
  hotspots: document.querySelectorAll(".hotspot").length
}));

await browser.close();

console.log(JSON.stringify({ orderId, info, errors: errors.slice(0, 8) }, null, 2));
if (errors.length > 0) {
  process.exitCode = 2;
}
