import assert from "node:assert/strict";
import { readFile, mkdir, writeFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { resolve } from "node:path";

const [origin, manifest, output] = process.argv.slice(2);
const password = process.env.WXXM_DEV_PASSWORD;
if (!/^http:\/\/127\.0\.0\.1:\d+$/.test(origin ?? "") || !password || !manifest || !output || process.env.WXXM_E2E_DB_PORT !== "13377") {
  throw new Error("Use only the verified isolated V24 QA instance (WXXM_E2E_DB_PORT=13377), with manifest and password configured");
}
const fixtures = JSON.parse(await readFile(manifest, "utf8"));
assert(fixtures.length === 3 && fixtures.every((item) => item.sn.startsWith("ASSET-QA-")), "Only dedicated QA device fixtures are allowed");
const require = createRequire(new URL("../../frontend/package.json", import.meta.url));
const { chromium, expect, request } = require("@playwright/test");
await mkdir(output, { recursive: true });
const report = { cases: [], errors: [] };
const auth = await request.newContext({ baseURL: origin });
const login = await (await auth.post("/api/auth/login", { data: { username: "admin", password } })).json();
assert.equal(login.code, 0);
const headers = { Authorization: `Bearer ${login.data.accessToken}` };
const api = await request.newContext({ baseURL: origin, extraHTTPHeaders: headers });
const browser = await chromium.launch({ channel: "msedge" });
const page = await browser.newPage({ baseURL: origin, viewport: { width: 1440, height: 900 }, locale: "zh-CN", reducedMotion: "reduce" });
page.on("pageerror", (error) => report.errors.push(error.message));
page.on("response", (response) => {
  const path = new URL(response.url()).pathname;
  if (path.includes("/fault-parts")) (report.requests ??= []).push({ path, method: response.request().method(), status: response.status() });
});
async function data(response) {
  const body = await response.json();
  assert(response.ok() && body.code === 0, body.msg ?? String(response.status()));
  return body.data;
}
async function choose(fixture) {
  await page.goto(`/orders/${fixture.orderId}`);
  await page.getByRole("tab", { name: "设备结构", exact: true }).click();
  const panel = page.getByRole("region", { name: "设备三维结构", exact: true });
  await expect(panel.locator('[data-asset-source="glb"]')).toBeVisible({ timeout: 30000 });
  await panel.locator(".parts__pick").filter({ hasText: "主板" }).press("Enter");
  return panel;
}
try {
  await page.goto("/login");
  await page.locator("#login-username").fill("admin");
  await page.locator("#login-password").fill(password);
  await page.locator("button[type=submit]").click();
  await expect(page.locator("#main-content h1").first()).toBeVisible({ timeout: 20000 });
  for (const fixture of fixtures) {
    const detail = await data(await api.get(`/api/orders/${fixture.orderId}`));
    const suffix = String(fixture.orderId);
    if (Number(detail.statusCode) === 10) {
      await data(await api.post(`/api/orders/${fixture.orderId}/actions`, {
        headers: { "Idempotency-Key": `v3-fault-${suffix}` },
        data: { action: "START_DIAGNOSIS", expectedVersion: detail.version, payload: {}, requestId: `v3-fault-${suffix}` }
      }));
    }
    assert.equal((await data(await api.get(`/api/orders/${fixture.orderId}`))).statusCode, 20, "Fault writes require actual S20 diagnosis state");
    const id = fixture.kind === "LAPTOP" ? "laptop-mainboard" : "mainboard";
    const current = await data(await api.get(`/api/orders/${fixture.orderId}/fault-parts`));
    if (current.some((part) => part.partId === id)) {
      await data(await api.delete(`/api/orders/${fixture.orderId}/fault-parts/${id}`));
    }
    let panel = await choose(fixture);
    const [start] = await Promise.all([
      page.waitForResponse((response) => new URL(response.url()).pathname.endsWith(`/orders/${fixture.orderId}/fault-parts`) && response.request().method() === "POST"),
      panel.getByRole("button", { name: "标记为故障部件", exact: true }).press("Enter")
    ]);
    await data(start);
    await expect(panel.getByRole("button", { name: "取消故障标记", exact: true })).toBeVisible();
    const marked = await data(await api.get(`/api/orders/${fixture.orderId}/fault-parts`));
    assert(marked.some((part) => part.partId === id && part.deviceKind === fixture.kind));
    panel = await choose(fixture);
    await expect(panel.getByText("已标记为本单故障部件", { exact: true })).toBeVisible();
    await panel.screenshot({ path: resolve(output, `${fixture.kind.toLowerCase()}-fault-reloaded.png`) });
    const [remove] = await Promise.all([
      page.waitForResponse((response) => new URL(response.url()).pathname.endsWith(`/orders/${fixture.orderId}/fault-parts/${id}`) && response.request().method() === "DELETE"),
      panel.getByRole("button", { name: "取消故障标记", exact: true }).press("Enter")
    ]);
    await data(remove);
    await expect(panel.getByRole("button", { name: "标记为故障部件", exact: true })).toBeVisible();
    const unmarked = await data(await api.get(`/api/orders/${fixture.orderId}/fault-parts`));
    assert(!unmarked.some((part) => part.partId === id));
    if (fixture.kind === "TABLET") {
      await panel.locator(".stage__toolbar").getByRole("button", { name: "重置视角", exact: true }).press("Enter");
      assert.equal(await panel.locator(".parts__pick").filter({ hasText: "已隐藏" }).count(), 0);
      await panel.locator(".stage").screenshot({ path: resolve(output, "tablet-reset.png") });
    }
    report.cases.push({ kind: fixture.kind, orderId: fixture.orderId, componentId: id, mark: true, reload: true, unmark: true });
  }
  assert.deepEqual(report.errors, []);
} catch (error) {
  report.failure = String(error);
  await page.screenshot({ path: resolve(output, "failure.png") }).catch(() => {});
  throw error;
} finally {
  await writeFile(resolve(output, "fault-review.json"), JSON.stringify(report, null, 2));
  await browser.close(); await api.dispose(); await auth.dispose();
}
