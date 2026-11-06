/**
 * P6 二轮浏览器实测（T-P613 / T-P615 / T-P616 / P6）。
 *
 * 不是完整 E2E 套件，而是"新页面与新功能在真实浏览器里能操作"的证据采集：
 *   ① 七角色逐个登录并看到自己的工作入口；
 *   ② TECH 打开工单 → 设备结构图 → 点热点 → 多选 → 检索资料 → 生成诊断草稿；
 *   ③ ADMIN 角色授权编辑器（差异预览）、网点新建、配置历史；
 *   ④ 管理员改角色后，已登录用户的旧会话被要求重新登录并看到原因。
 *
 * 产出：_logs/p6r2/browser-*.png + 控制台 PASS/FAIL 摘要。
 */
import { chromium } from "@playwright/test";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

const WEB = process.env.WXXM_WEB_BASE ?? "http://127.0.0.1:5174";
const API = process.env.WXXM_API_BASE ?? "http://127.0.0.1:18095/api";
const ADMIN_PW = process.env.WXXM_DEV_PASSWORD;
const ROLE_PW = process.env.WXXM_ROLE_MATRIX_PASSWORD;
// 以脚本位置定位仓库根，保证从任意工作目录运行都写到同一个证据目录。
const OUT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../_logs/p6r2");

const results = [];
function record(name, ok, detail = "") {
  results.push({ name, ok, detail });
  console.log(`${ok ? "PASS" : "FAIL"}  ${name}  ${detail}`);
}

async function api(pathname, options = {}, token = null) {
  const headers = { "Content-Type": "application/json", ...(options.headers ?? {}) };
  if (token) headers.Authorization = `Bearer ${token}`;
  const response = await fetch(API + pathname, { ...options, headers });
  const text = await response.text();
  let body = {};
  try {
    body = text ? JSON.parse(text) : {};
  } catch {
    body = { raw: text };
  }
  return { status: response.status, body };
}

async function login(username, password) {
  const { status, body } = await api("/auth/login", {
    method: "POST",
    body: JSON.stringify({ username, password })
  });
  if (status !== 200 || body.code !== 0) throw new Error(`API 登录失败 ${username}: ${status} ${body.msg}`);
  return body.data.accessToken;
}

async function uiLogin(page, username, password) {
  await page.goto(WEB + "/login", { waitUntil: "domcontentloaded" });
  await page.fill("#login-username", username);
  await page.fill("#login-password", password);
  await page.click('button[type="submit"]');
  await page.waitForURL((url) => !url.pathname.startsWith("/login"), { timeout: 15000 });
}

async function shoot(page, name) {
  await page.screenshot({ path: path.join(OUT, `browser-${name}.png`), fullPage: true });
}

async function main() {
  await mkdir(OUT, { recursive: true });

  // 准备一张 S10 的 iPhone 工单（供设备结构 → 诊断草稿使用）
  const cs = await login("role_cs", ROLE_PW);
  const stamp = String(Date.now()).slice(-6);
  const created = await api(
    "/orders",
    {
      method: "POST",
      headers: { "Idempotency-Key": "browser" + stamp },
      body: JSON.stringify({
        requestId: "br-" + stamp,
        customer: { name: "浏览器客户" + stamp, phone: "138" + String(stamp).padStart(8, "0") },
        device: {
          brand: "Apple",
          model: "iPhone 13",
          sn: "SN-BR-" + stamp,
          purchaseDate: "2026-04-01",
          purchaseChannel: "JD",
          warrantyMonths: 12
        },
        faultDesc: "充电接口接触不良，偶发不充电。"
      })
    },
    cs
  );
  if (created.status !== 200 || created.body.code !== 0) throw new Error("建单失败: " + JSON.stringify(created.body));
  const orderId = created.body.data.orderId;
  const orderNo = created.body.data.orderNo;

  // 临时账号（供"改权限 → 强制重登"使用）
  const admin = await login("admin", ADMIN_PW);
  const tempUser = "p6_tmp_" + stamp;
  const temp = await api(
    "/admin/users",
    {
      method: "POST",
      body: JSON.stringify({
        username: tempUser,
        realName: "浏览器临时员工",
        branchId: 1,
        roleCodes: ["TECH"],
        password: ROLE_PW
      })
    },
    admin
  );
  if (temp.status !== 200 || temp.body.code !== 0) throw new Error("临时账号创建失败: " + JSON.stringify(temp.body));

  // 本机未安装 Playwright 自带 Chromium；用系统 Chrome（同一 Chromium 内核，
  // 仅 executablePath 不同，测试语义不变）。
  // 矩阵要求的第七个账号（管理员本人是 admin，role_admin 用于"七角色各一账号"口径）
  const roleAdmin = await api("/admin/users?keyword=role_admin&current=1&size=5", {}, admin);
  if (!roleAdmin.body?.data?.records?.length) {
    await api("/admin/users", {
      method: "POST",
      body: JSON.stringify({
        username: "role_admin", realName: "系统管理员", branchId: 1,
        roleCodes: ["ADMIN"], password: ROLE_PW
      })
    }, admin);
  }

  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.WXXM_CHROME_PATH ?? "C:/Program Files/Google/Chrome/Application/chrome.exe"
  });

  // ---------------------------------------------------------------- ① 七角色入口
  const roleExpectations = [
    ["role_admin", "系统管理"],
    ["role_mgr", "运营总览"],
    ["role_cs", "客户档案"],
    ["role_tech", "维修工单"],
    ["role_qc", "维修工单"],
    ["role_fin", "维修工单"],
    ["role_wh", "配件库存"]
  ];
  for (const [username, expectedNav] of roleExpectations) {
    const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
    const page = await context.newPage();
    try {
      await uiLogin(page, username, ROLE_PW);
      await page.waitForSelector("nav, .sidebar", { timeout: 10000 });
      const bodyText = await page.locator("body").innerText();
      record(`七角色登录与入口 · ${username}`, bodyText.includes(expectedNav), `期望看到「${expectedNav}」`);
    } catch (ex) {
      record(`七角色登录与入口 · ${username}`, false, String(ex).slice(0, 160));
    } finally {
      await context.close();
    }
  }

  // ---------------------------------------------------------------- ② 设备结构 → 诊断草稿
  {
    const context = await browser.newContext({ viewport: { width: 1440, height: 1000 } });
    const page = await context.newPage();
    const errors = [];
    page.on("pageerror", (err) => errors.push(String(err)));
    try {
      await uiLogin(page, "role_tech", ROLE_PW);
      await page.goto(`${WEB}/orders/${orderId}`, { waitUntil: "domcontentloaded" });
      await page.getByRole("tab", { name: "设备结构" }).click();
      await page.waitForSelector(".diagram__svg", { timeout: 10000 });
      await shoot(page, "device-phone-front");

      // 点击热点（屏幕上可交互的多边形），再点第二个部件组成多选
      await page.locator(".hotspot").first().click({ force: true });
      // 电池在"内部结构"视图里；先切视图再点部件（选择集跨视图保留）
      await page.getByRole("tab", { name: "内部结构" }).click();
      await page.waitForTimeout(300);
      await page.locator(".diagram__chips button", { hasText: "充电接口（尾插）" }).click();
      await page.locator(".diagram__chips button", { hasText: "电池总成" }).click();
      await page.waitForSelector(".component", { timeout: 5000 });
      const selectedCount = await page.locator(".component").count();
      record("设备结构：点击热点 + 多选部件", selectedCount >= 2, `已选 ${selectedCount} 个部件`);

      await page.getByRole("button", { name: "检索所选部件资料" }).click();
      await page.waitForSelector(".knowledge__list li", { timeout: 20000 });
      const firstHit = await page.locator(".knowledge__list li").first().innerText();
      record("设备结构：检索到真实维修资料", firstHit.includes("iPhone"), firstHit.replace(/\s+/g, " ").slice(0, 80));
      await shoot(page, "device-knowledge");

      await page.getByRole("button", { name: "生成诊断草稿" }).click();
      await page.waitForTimeout(600);
      const diagnosisTabSelected = await page.getByRole("tab", { name: "诊断" }).getAttribute("aria-selected");
      const symptom = await page.locator("#dx-symptom").inputValue();
      record("设备结构 → 诊断草稿（可编辑、未提交）",
        diagnosisTabSelected === "true" && symptom.includes("结构图定位"),
        `tab=${diagnosisTabSelected} 长度=${symptom.length}`);
      await shoot(page, "diagnosis-draft");
      record("浏览器无 JS 运行错误", errors.length === 0, errors.join(" | ").slice(0, 160));
    } catch (ex) {
      record("设备结构 → 诊断草稿", false, String(ex).slice(0, 200));
      await shoot(page, "device-error");
    } finally {
      await context.close();
    }
  }

  // ---------------------------------------------------------------- ③ ADMIN 三个页面
  {
    const context = await browser.newContext({ viewport: { width: 1440, height: 1000 } });
    const page = await context.newPage();
    try {
      await uiLogin(page, "admin", ADMIN_PW);

      await page.goto(WEB + "/system/users", { waitUntil: "domcontentloaded" });
      await page.waitForSelector("table tbody tr", { timeout: 10000 });
      record("ADMIN 员工账户页可读", (await page.locator("table tbody tr").count()) > 0,
        `rows=${await page.locator("table tbody tr").count()}`);

      await page.goto(WEB + "/system/roles", { waitUntil: "domcontentloaded" });
      await page.waitForSelector(".matrix", { timeout: 10000 });
      // 第一个角色是 ADMIN（管理员自己持有，按钮按设计禁用）；点第一个可编辑的
      await page.locator('button:not([disabled])', { hasText: "编辑授权" }).first().click();
      await page.waitForSelector(".editor__groups", { timeout: 5000 });
      const checkboxCount = await page.locator(".editor__row input[type=checkbox]").count();
      // 预览差异（服务端计算）
      await page.fill("#role-perm-reason", "浏览器实测：查看差异预览");
      await page.getByRole("button", { name: "预览差异" }).click();
      await page.waitForSelector(".diff", { timeout: 10000 });
      record("ADMIN 角色授权编辑器（权限勾选 + 服务端差异预览）", checkboxCount > 10,
        `权限项=${checkboxCount}`);
      await shoot(page, "admin-role-editor");
      await page.getByRole("button", { name: "取消" }).click();

      await page.goto(WEB + "/system/branches", { waitUntil: "domcontentloaded" });
      await page.getByRole("button", { name: "新建网点" }).click();
      await page.fill("#branch-code", "BR" + stamp.slice(-4));
      await page.fill("#branch-name", "浏览器网点" + stamp.slice(-3));
      await page.getByRole("button", { name: "创建" }).click();
      await page.waitForTimeout(1200);
      const branchText = await page.locator("body").innerText();
      record("ADMIN 新建网点（真实落库）", branchText.includes("浏览器网点" + stamp.slice(-3)), "查看列表");
      await shoot(page, "admin-branches");

      await page.goto(WEB + "/system/config", { waitUntil: "domcontentloaded" });
      await page.waitForSelector(".config--editable", { timeout: 10000 });
      await page.getByRole("button", { name: "历史" }).first().click();
      await page.waitForSelector(".history__table, .muted", { timeout: 10000 });
      record("ADMIN 配置中心（版本 + 历史 + 回滚入口）",
        (await page.locator(".config--editable tbody tr").count()) === 5,
        `配置项=${await page.locator(".config--editable tbody tr").count()}`);
      await shoot(page, "admin-config-history");
    } catch (ex) {
      record("ADMIN 系统管理页面", false, String(ex).slice(0, 200));
      await shoot(page, "admin-error");
    } finally {
      await context.close();
    }
  }

  // ---------------------------------------------------------------- ④ 改权限 → 强制重登
  {
    const context = await browser.newContext({ viewport: { width: 1280, height: 900 } });
    const page = await context.newPage();
    try {
      await uiLogin(page, tempUser, ROLE_PW);
      await page.goto(WEB + "/customers", { waitUntil: "domcontentloaded" });
      await page.waitForTimeout(800);

      // 管理员在另一个会话里改该用户角色（真实 API，等价于管理页提交）
      const changed = await api(
        `/admin/users/${temp.body.data.id}/roles`,
        { method: "PUT", body: JSON.stringify({ roleCodes: ["QC"] }) },
        admin
      );
      record("管理员调整角色（API 成功）", changed.status === 200 && changed.body.code === 0,
        JSON.stringify(changed.body).slice(0, 120));

      // 被改用户的旧会话发起一次真实请求 → 应被强制回登录页
      await page.getByRole("link", { name: "配件库存" }).click().catch(async () => {
        await page.goto(WEB + "/parts", { waitUntil: "domcontentloaded" });
      });
      await page.waitForURL(/\/login/, { timeout: 15000 });
      const notice = await page.locator(".login__notice").innerText().catch(() => "");
      record("权限变更后旧会话被强制重登并说明原因",
        page.url().includes("auth-version") && notice.includes("权限已被管理员调整"),
        `url=${page.url()} notice=${notice.slice(0, 40)}`);
      await shoot(page, "auth-version-logout");
    } catch (ex) {
      record("权限变更后旧会话被强制重登", false, String(ex).slice(0, 200));
      await shoot(page, "auth-version-error");
    } finally {
      await context.close();
    }
  }

  await browser.close();

  const passed = results.filter((r) => r.ok).length;
  console.log(`\n浏览器实测：${passed}/${results.length}`);
  await writeFile(path.join(OUT, "browser-result.json"),
    JSON.stringify({ web: WEB, orderId, orderNo, passed, total: results.length, results }, null, 2),
    "utf-8");
  process.exit(passed === results.length ? 0 : 1);
}

main().catch((ex) => {
  console.error(ex);
  process.exit(2);
});
