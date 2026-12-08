import { readFileSync as readReleaseLock } from "node:fs";
const releaseLock = JSON.parse(readReleaseLock(new URL("../release/asset-active.lock.json", import.meta.url), "utf8"));
import assert from "node:assert/strict";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { resolve } from "node:path";

const [origin, output, manifest, revision] = process.argv.slice(2);
const password = process.env.WXXM_DEV_PASSWORD;
if (!/^http:\/\/127\.0\.0\.1:\d+$/.test(origin ?? "") || !output || !manifest || !password) {
  throw new Error("Specify the isolated web origin, screenshot directory, samples JSON and WXXM_DEV_PASSWORD");
}
const require = createRequire(new URL("../../frontend/package.json", import.meta.url));
const { chromium, expect, request } = require("@playwright/test");
const { AxeBuilder } = require("@axe-core/playwright");
const devices = {
  LAPTOP: { focus: ["左风扇", "散热模组", "主板"], count: 15 },
  PHONE: { focus: ["主板", "后置摄像头", "充电"], count: 11 },
  TABLET: { focus: ["主板", "充电", "扬声器"], count: 8 },
};
const samples = await readFile(manifest, "utf8").then(JSON.parse).catch((error) => {
  if (error.code !== "ENOENT") throw error;
  return null;
});

async function createSamples() {
  const api = await request.newContext({ baseURL: origin });
  try {
    const login = await (await api.post("/api/auth/login", { data: { username: "admin", password } })).json();
    assert.equal(login.code, 0);
    const fixtures = [];
    for (const [index, kind] of Object.keys(devices).entries()) {
      const suffix = `${Date.now().toString().slice(-7)}${index}`;
      const model = `3D 验收 ${kind}`;
      const sn = `ASSET-QA-${suffix}`;
      const requestId = `asset-${kind}-${suffix}`;
      const response = await api.post("/api/orders", {
        headers: { Authorization: `Bearer ${login.data.accessToken}`, "Idempotency-Key": requestId },
        data: { customer: { name: "3D验收客户", phone: `139${suffix}`, type: 1 },
          device: { brand: "结构验收", model, sn, deviceKind: kind, purchaseDate: "2026-06-01", warrantyMonths: 24 },
          faultDesc: "结构视图验收", requestId },
      });
      const body = await response.json();
      assert.equal(body.code, 0, body.msg);
      fixtures.push({ kind, model, sn, orderId: body.data.orderId });
    }
    await writeFile(manifest, JSON.stringify(fixtures, null, 2));
    return fixtures;
  } finally {
    await api.dispose();
  }
}

await mkdir(output, { recursive: true });
const fixtures = samples ?? await createSamples();
const browser = await chromium.launch({ channel: "msedge" });
const context = await browser.newContext({ baseURL: origin, viewport: { width: 1440, height: 900 },
  locale: "zh-CN", timezoneId: "Asia/Shanghai", colorScheme: "light", reducedMotion: "reduce" });
const page = await context.newPage();
const report = { browser: browser.version(), viewport: page.viewportSize(), cases: [], a11y: [], fallback: [], errors: [] };
page.on("pageerror", (error) => report.errors.push(error.message));

async function capture(panel, kind, entrance, name) {
  await page.mouse.move(8, 8);
  await page.evaluate(() => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve))));
  await panel.locator(".stage").screenshot({ path: resolve(output, `${kind.toLowerCase()}-${entrance}-${name}.png`) });
}

try {
  await page.goto("/login");
  await page.locator("#login-username").fill("admin");
  await page.locator("#login-password").fill(password);
  await page.locator("button[type=submit]").click();
  await expect(page.locator("#main-content h1").first()).toBeVisible({ timeout: 20000 });
  for (const fixture of fixtures) {
    const { kind, model, sn, orderId } = fixture;
    for (const entrance of ["order", "archive"]) {
      let start;
      if (entrance === "order") {
        await page.goto(`/orders/${orderId}`);
        start = performance.now();
        await page.getByRole("tab", { name: "设备结构", exact: true }).click();
      } else {
        await page.goto("/devices");
        await page.locator("#device-sn").fill(sn);
        await page.getByRole("button", { name: "查询", exact: true }).click();
        start = performance.now();
        await page.getByRole("row").filter({ hasText: sn }).getByRole("button", { name: `查看 ${model} 的 3D 结构`, exact: true }).click();
      }
      const panel = page.getByRole("region", { name: "设备三维结构", exact: true });
      await expect(panel).toHaveAttribute("data-device-kind", kind);
      await expect(panel.locator('[data-asset-source="glb"]')).toBeVisible({ timeout: 30000 });
      const readyMs = Math.round(performance.now() - start);
      const transfer = await page.evaluate((suffix) => {
        const entry = performance.getEntriesByType("resource").find(item => item.name.endsWith(suffix));
        return entry ? { durationMs: Math.round(entry.duration), transferBytes: entry.transferSize } : null;
      }, `/${kind.toLowerCase()}-generic-${revision ?? "v1"}.glb`);
      await expect(panel.locator(".parts__pick")).toHaveCount(devices[kind].count);
      const slider = panel.getByRole("slider", { name: "拆解进度" });
      await expect(slider).toHaveValue("0");
      await capture(panel, kind, entrance, "assembled");
      await page.screenshot({ path: resolve(output, `${kind.toLowerCase()}-${entrance}-page.png`) });
      const stages = panel.getByRole("group", { name: "拆解阶段" }).getByRole("button");
      await stages.nth(1).click();
      await expect(stages.nth(1)).toHaveAttribute("aria-pressed", "true");
      await slider.press("End");
      await expect(slider).toHaveValue("100");
      await capture(panel, kind, entrance, "exploded");
      const isolate = panel.getByRole("button", { name: "隔离选中部件", exact: true });
      for (const [index, focus] of devices[kind].focus.entries()) {
        if (kind === "TABLET") await panel.getByRole("button", { name: "后视图", exact: true }).press("Enter");
        const part = panel.locator(".parts__pick").filter({ hasText: focus });
        await part.press("Enter");
        await expect(part).toHaveAttribute("aria-pressed", "true");
        await isolate.press("Enter");
        await expect(isolate).toHaveAttribute("aria-pressed", "true");
        await capture(panel, kind, entrance, `detail-${index + 1}`);
        await isolate.press("Enter");
      }
      const reset = panel.locator(".stage__toolbar").getByRole("button", { name: "重置视角", exact: true });
      if (revision === "v2") await reset.click();
      else await reset.press("Enter");
      await expect(slider).toHaveValue("0");
      report.cases.push({ kind, entrance, readyMs, transfer, selected: devices[kind].focus, actions: ["load", "stage", "explode", "keyboard-select", "isolate", "reset"] });
      if (revision === "v2") {
        await expect(panel.getByText("通用结构示意，部件布局以实际设备为准。", { exact: true })).toBeVisible();
        await expect(panel.getByRole("link", { name: /^CC/ })).toBeVisible();
        const result = await new AxeBuilder({ page }).include(".viewer").withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"]).analyze();
        report.a11y.push({ kind, entrance, violations: result.violations.map(({ id, nodes }) => ({ id, nodes: nodes.map(({ target }) => target) })) });
      }
    }
  }
  if (revision === "v2") {
    for (const { kind, orderId, model, sn } of fixtures) {
      const pattern = `**/${releaseLock.assets.find(a => a.kind === kind.toLowerCase()).fileName}*`;
      await page.route(pattern, (route) => route.abort());
      await page.goto(`/orders/${orderId}`);
      await page.getByRole("tab", { name: "设备结构", exact: true }).click();
      const panel = page.getByRole("region", { name: "设备三维结构", exact: true });
      await expect(panel.locator('[data-asset-source="parts"]')).toBeVisible();
      await expect(panel.getByRole("alert").filter({ hasText: /三维资产暂不可用/ })).toBeVisible();
      const part = panel.locator(".parts__pick").filter({ hasText: devices[kind].focus[0] });
      await part.press("Enter");
      await expect(part).toHaveAttribute("aria-pressed", "true");
      report.fallback.push({ kind, entrance: "order", partSelectable: true });
      await page.goto("/devices");
      await page.locator("#device-sn").fill(sn);
      await page.getByRole("button", { name: "查询", exact: true }).click();
      await page.getByRole("row").filter({ hasText: sn }).getByRole("button", { name: `查看 ${model} 的 3D 结构`, exact: true }).click();
      await expect(panel.locator('[data-asset-source="parts"]')).toBeVisible();
      await expect(panel.getByRole("alert").filter({ hasText: /三维资产暂不可用/ })).toBeVisible();
      await part.press("Enter");
      await expect(part).toHaveAttribute("aria-pressed", "true");
      report.fallback.push({ kind, entrance: "archive", partSelectable: true });
      await page.unroute(pattern);
    }
  }
  assert.deepEqual(report.errors, []);
} finally {
  await writeFile(resolve(output, "checks.json"), JSON.stringify(report, null, 2));
  await browser.close();
}
