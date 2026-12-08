import { readFileSync as readReleaseLock } from "node:fs";
const releaseLock = JSON.parse(readReleaseLock(new URL("../release/asset-active.lock.json", import.meta.url), "utf8"));
import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { mkdir, writeFile } from "node:fs/promises";
import { resolve } from "node:path";

const [origin, output, ...requested] = process.argv.slice(2);
if (!/^http:\/\/127\.0\.0\.1:\d+$/.test(origin ?? "") || !output) {
  throw new Error("Usage: node tools/models/browser-review.mjs http://127.0.0.1:<port> <output-directory> [phone tablet laptop]");
}
const devices = {
  phone: { tab: "手机", count: 11, focus: "电池" },
  tablet: { tab: "平板", count: 8, focus: "主板" },
  laptop: { tab: "笔记本", count: 15, focus: "散热模组" },
};
const require = createRequire(new URL("../../frontend/package.json", import.meta.url));
const { chromium } = require("@playwright/test");
const browser = await chromium.launch({ channel: "msedge" });
await mkdir(output, { recursive: true });
const context = await browser.newContext({ locale: "zh-CN", viewport: { width: 1440, height: 900 }, reducedMotion: "reduce" });
const page = await context.newPage();
page.setDefaultTimeout(15_000);
const report = { browser: browser.version(), viewport: page.viewportSize(), webgl: null, devices: [], errors: [] };
page.on("pageerror", (error) => report.errors.push(error.message));

await page.addInitScript(() => {
  window.modelRenderDraws = 0;
  for (const GL of [window.WebGLRenderingContext, window.WebGL2RenderingContext]) {
    if (!GL) continue;
    for (const method of ["drawArrays", "drawElements", "drawElementsInstanced"]) {
      const draw = GL.prototype[method];
      if (!draw) continue;
      GL.prototype[method] = function (...args) {
        window.modelRenderDraws++;
        return draw.apply(this, args);
      };
    }
  }
});

const button = (name) => page.getByRole("button", { name, exact: true });
const slider = page.getByRole("slider", { name: /拆解/ });
const assetPath = (kind) => `/assets/repair-models/${releaseLock.assets.find(a => a.kind === kind.toLowerCase()).fileName}`;
const asset = (kind) => page.waitForResponse((response) => new URL(response.url()).pathname === assetPath(kind));
const snap = async (kind, name) => {
  await page.evaluate(() => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))));
  await page.screenshot({ path: resolve(output, `${kind}-${name}.png`) });
};

try {
  const network = asset("tablet");
  await page.goto(`${origin}/lab/models`, { waitUntil: "domcontentloaded" });
  const initial = await network;
  assert(initial.ok(), `Tablet GLB could not be loaded: ${initial.status()}`);
  const glb = page.locator('[data-asset-source="glb"]');
  await glb.waitFor();
  await page.waitForFunction(() => window.modelRenderDraws > 0);
  report.webgl = await page.locator(".lab__canvas canvas").evaluate((canvas) => {
    const gl = canvas.getContext("webgl2") ?? canvas.getContext("webgl");
    const renderer = gl?.getExtension("WEBGL_debug_renderer_info");
    return renderer ? gl.getParameter(renderer.UNMASKED_RENDERER_WEBGL) : gl?.getParameter(gl.RENDERER);
  });

  let current = "tablet";
  for (const kind of requested.length ? requested : Object.keys(devices)) {
    const device = devices[kind];
    assert(device, `Unknown device: ${kind}`);
    const loadedAt = performance.now();
    const draws = await page.evaluate(() => window.modelRenderDraws);
    const response = current === kind && kind === "tablet"
      ? initial : (await Promise.all([asset(kind), button(device.tab).click()]))[0];
    current = kind;
    assert(response.ok(), `${kind} GLB could not be loaded: ${response.status()}`);
    await response.finished();
    await glb.waitFor();
    await page.waitForFunction((prior) => window.modelRenderDraws > prior, draws);
    const stats = await page.locator(".lab__stats strong").allTextContents();
    assert.equal(Number(stats[0]), device.count);
    assert(stats.slice(1).every((number) => Number(number.replace(/\D/g, "")) > 0));
    report.devices.push({ kind, bytes: Number(response.headers()["content-length"]), readyMsAfterSelect: Math.round(performance.now() - loadedAt), stats });
    await button("复位").click();
    assert.equal(await slider.inputValue(), "0");
    await snap(kind, "assembled");
    for (const [name, english] of [["正面", "front"], ["背面", "back"], ["侧面", "side"]]) {
      await button(name).click();
      await snap(kind, english);
    }
    await button("复位").click();
    await slider.press("Home");
    for (let step = 0; step < 45; step++) await slider.press("ArrowRight");
    assert.equal(await slider.inputValue(), "0.45");
    await snap(kind, "layered");
    await slider.press("End");
    assert.equal(await slider.inputValue(), "1");
    await snap(kind, "exploded");
    await page.locator(".lab__parts").getByRole("button", { name: new RegExp(`^${device.focus} `) }).click();
    assert.equal(await page.locator(".lab__parts button.is-on").count(), 1);
    await snap(kind, "selected");
    await button("复位").click();
    assert.equal(await slider.inputValue(), "0");
  }

  await page.route(`**${assetPath("tablet")}`, (route) => route.abort());
  await page.reload({ waitUntil: "domcontentloaded" });
  await page.getByRole("alert").filter({ hasText: "三维资产暂不可用" }).waitFor();
  assert.equal(await page.locator(".lab__parts button").count(), 8);
  report.partsFallback = true;
  assert.deepEqual(report.errors, []);
} catch (error) {
  report.failure = String(error);
  throw error;
} finally {
  await writeFile(resolve(output, "browser-report.json"), JSON.stringify(report, null, 2));
  await browser.close();
}
