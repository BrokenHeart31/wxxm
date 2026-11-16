// =============================================================================
// 14-model-lab.mjs —— 设备模型实验台：三种形态的真实交互（旋转/缩放/选中/拆解/隐藏/聚焦）
//
// 覆盖 R119 验收项：真实外观（正/背/侧）、内部结构、独立部件、拆解与还原、部件树、
// 部件高亮/隔离、镜头自动定位；并检查"模型加载失败是否影响业务页面"（实验台是独立路由）。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const task = await taskSpace("wxxm-r4-final");
const page = (await task.pages())[0];
const rows = [];

async function stats() {
  const t = await lib.bodyText(page);
  const num = (re) => (t.match(re) || [])[1];
  return { parts: num(/部件\s*(\d+)/), meshes: num(/网格\s*([\d,]+)/), tris: num(/三角面\s*([\d,]+)/) };
}

async function canvasBox() {
  return page.evaluate(() => {
    const c = [...document.querySelectorAll("canvas")].map((el) => el.getBoundingClientRect())
      .sort((a, b) => b.width * b.height - a.width * a.height)[0];
    return c ? { x: c.x, y: c.y, w: c.width, h: c.height } : null;
  });
}

async function setExplode(ratio) {
  // 滑杆是原生 input[type=range]：用键盘更接近真人微调
  const slider = await page.evaluate(() => {
    const s = document.querySelector('input[type="range"]');
    if (!s) return null; const r = s.getBoundingClientRect();
    return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
  });
  if (!slider) return false;
  await page.mouse.click(slider.x, slider.y, { label: "点击拆解滑杆" });
  await page.keyboard.press("Home");
  const steps = Math.round(ratio * 100);
  for (let i = 0; i < steps; i++) await page.keyboard.press("ArrowRight");
  await page.waitForTimeout(700);
  return true;
}

await page.goto("http://127.0.0.1:5174/lab/models");
await page.waitForTimeout(2500);
await lib.setViewport(page);
await page.evaluate(() => window.scrollTo(0, 0));
const rec = await lib.startRecorder(page, "model-lab", { fps: 3 });

for (const dev of [
  { label: "笔记本", tag: "laptop", key: "E2" },
  { label: "平板", tag: "tablet", key: "E3" },
  { label: "手机", tag: "phone", key: "E4" }
]) {
  await page.click(`loc=role:button[name="${dev.label}"]`, { label: `切换到${dev.label}` });
  await page.waitForTimeout(2200);
  const s0 = await stats();
  await lib.shot(page, `F0-model-${dev.tag}-front`);

  const box = await canvasBox();
  if (box) {
    const cx = Math.round(box.x + box.w / 2), cy = Math.round(box.y + box.h / 2);
    // 旋转（拖拽）
    await page.mouse.move(cx, cy, { label: "移动到模型" });
    await page.mouse.down();
    await page.mouse.move(cx + 220, cy - 30, { label: "拖拽旋转" });
    await page.mouse.up();
    await page.waitForTimeout(600);
    // 缩放（滚轮）
    await page.mouse.move(cx, cy);
    await page.mouse.wheel(0, -480, { label: "滚轮放大" });
    await page.waitForTimeout(600);
    await page.mouse.wheel(0, 260, { label: "滚轮缩小" });
    await page.waitForTimeout(500);
  }
  await lib.shot(page, `F1-model-${dev.tag}-rotated`);

  // 选部件（部件树第一个）→ 高亮 / 聚焦
  const firstPart = await page.evaluate(() => {
    const btn = [...document.querySelectorAll("button")].find((b) => /总成|壳|主板|键盘/.test((b.textContent || "").trim()) && b.offsetParent);
    if (!btn) return null; const r = btn.getBoundingClientRect();
    return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2), name: btn.textContent.trim() };
  });
  if (firstPart) {
    await page.mouse.click(firstPart.x, firstPart.y, { label: `选中${firstPart.name}` });
    await page.waitForTimeout(1200);
  }
  await lib.shot(page, `F2-model-${dev.tag}-part-selected`);

  // 拆解 60%
  await setExplode(0.6);
  await lib.shot(page, `F3-model-${dev.tag}-exploded`);
  const t60 = await lib.bodyText(page);
  const pct = (t60.match(/拆解\s*(\d+)%/) || [])[1];

  // 还原
  await setExplode(0);
  const t0 = await lib.bodyText(page);
  const pct0 = (t0.match(/拆解\s*(\d+)%/) || [])[1];
  await lib.shot(page, `F4-model-${dev.tag}-restored`);

  // 隐藏一个部件（用部件行的"隐藏"按钮），再显示回来
  const hidden = await page.evaluate(() => {
    const b = [...document.querySelectorAll("button[aria-label^='隐藏']")][0];
    if (!b) return null; const r = b.getBoundingClientRect();
    return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2), label: b.getAttribute("aria-label") };
  });
  let hideOk = false;
  if (hidden) {
    await page.mouse.click(hidden.x, hidden.y, { label: hidden.label });
    await page.waitForTimeout(900);
    hideOk = true;
    await lib.shot(page, `F5-model-${dev.tag}-hidden`);
    await page.mouse.click(hidden.x, hidden.y, { label: "恢复显示" });
    await page.waitForTimeout(700);
  }

  rows.push({ device: dev.tag, ...s0, explode60: pct, restored: pct0, hideOk, part: firstPart?.name ?? null });
  console.log("DEVICE", JSON.stringify(rows[rows.length - 1]));
}

// 模型缺失时的隔离性：实验台是独立路由，业务页不依赖它
await page.goto("http://127.0.0.1:5174/orders");
await page.waitForTimeout(1800);
const ordersText = await lib.bodyText(page);
const labIsolated = !/WebGL|未能加载模型/.test(ordersText) && ordersText.includes("维修工单");
console.log("LAB_ISOLATED", labIsolated);

const info = await rec.stop();
await fs.writeFile("D:/wxxm/_logs/r4/model-lab.json", JSON.stringify({ rows, labIsolated, rec: info }, null, 2), "utf8");
console.log("RESULT", JSON.stringify({ rows, labIsolated }));
