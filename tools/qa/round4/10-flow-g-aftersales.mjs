// =============================================================================
// 10-flow-g-aftersales.mjs —— 流程 G：售后事件（返修）与关联追溯
//
// 角色：cs01（有 after_sales:create）· 原工单 9991262（已交付 70）
// 真实操作：售后页签 → 新建售后事件（类型=返修）→ 填写原因 → 创建 →
//          列表出现该事件，可回看原工单与历史维修。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const orderId = Number((await fs.readFile("D:/wxxm/_logs/r4/order-id.txt", "utf8")).trim());
const pw = await lib.readPassword();
const steps = [];
const step = (n, o = {}) => { steps.push({ step: n, ...o }); console.log("STEP", n, JSON.stringify(o)); };

const cs = await taskSpace("wxxm-r4-cs");
const page = (await cs.pages())[0];
await page.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await page.waitForTimeout(2200);
await lib.setViewport(page);
await page.evaluate(() => window.scrollTo(0, 0));
const rec = await lib.startRecorder(page, "flow-g", { fps: 3 });

await page.click('loc=role:tab[name="售后"]', { label: "切换到售后" });
await page.waitForTimeout(1200);
await page.click("text=新建售后事件", { label: "新建售后事件" });
await page.waitForTimeout(1000);

// 事件类型：返修（下拉是原生 select）
const selects = await page.evaluate(() => [...document.querySelectorAll("select")].map((s, i) => ({ i, opts: [...s.options].map((o) => o.text) })));
console.log("SELECTS", JSON.stringify(selects));
const repairIdx = (selects.find((s) => s.opts.some((o) => o.includes("返修"))) || {}).i ?? 0;
await page.selectOption(`select >> nth=${repairIdx}`, { label: "返修（关闭时派生新工单）" }).catch(async () => {
  await page.selectOption(`select >> nth=${repairIdx}`, { index: 0 });
});
await page.waitForTimeout(400);

await page.click('textarea[placeholder="客户反馈更换后屏幕仍有闪烁"]', { label: "点击事件原因" });
await page.keyboard.type("客户取机后第 2 天反馈屏幕右下角再次出现闪烁，要求返修并延长质保。", { delay: 8 });
await lib.shot(page, "A6-flowG-2-aftersales-form");
step("填写售后事件", { type: "返修" });

const createAt = await page.evaluate(() => {
  const b = [...document.querySelectorAll("button")].find((x) => (x.textContent || "").trim() === "创建事件");
  if (!b) return null; const r = b.getBoundingClientRect();
  return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
});
if (!createAt) throw new Error("找不到创建事件按钮");
await page.mouse.click(createAt.x, createAt.y, { label: "创建售后事件" });
await page.waitForTimeout(2800);
const after = await lib.bodyText(page);
await lib.shot(page, "A7-flowG-3-aftersales-created");
step("创建结果", { created: !after.includes("暂无售后事件") });

const caseNo = (after.match(/(AS\d{8,}|SH\d{8,}|售后单号[：: ]*([A-Z0-9-]+))/) || [])[0];
const checks = { caseCreated: !after.includes("暂无售后事件"), linkedToOriginal: after.includes("WX20261113000005") };
console.log("CHECKS", JSON.stringify(checks), "caseNo", caseNo);
const recInfo = await rec.stop();
console.log("REC", JSON.stringify(recInfo));
await fs.writeFile("D:/wxxm/_logs/r4/flow-g.json", JSON.stringify({ orderId, caseNo, checks, steps }, null, 2), "utf8");
console.log("RESULT", JSON.stringify({ checks, caseNo }));
