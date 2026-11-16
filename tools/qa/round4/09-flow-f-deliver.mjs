// =============================================================================
// 09-flow-f-deliver.mjs —— 流程 F：财务核对 → 交付签收 → 终态与时间线
//
// 财务 fin01：在只读账户里核对保修结论与应收金额（截图）。
// 客服 cs01：填写签收人 / 实收金额 / 签名附件，确认交付 → 70 已交付（终态）。
// 最后回看时间线，确认每一步都有流水。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const orderId = Number((await fs.readFile("D:/wxxm/_logs/r4/order-id.txt", "utf8")).trim());
const pw = await lib.readPassword();
const steps = [];
const step = (n, o = {}) => { steps.push({ step: n, ...o }); console.log("STEP", n, JSON.stringify(o)); };

// 1. 财务核对（只读）
const fin = await taskSpace("wxxm-r4-fin");
const fp = (await fin.pages())[0];
await lib.login(fp, "fin01", pw);
await fp.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await fp.waitForTimeout(2300);
await lib.setViewport(fp);
const finText = await lib.bodyText(fp);
await lib.shot(fp, "A1-flowF-2-finance-check");
step("财务核对", {
  warranty: (finText.match(/保修\s*(在保|保外|待判定)/) || [])[1],
  amount: (finText.match(/应付总额\s*¥?\s*([\d,.]+)/) || [])[1],
  receivable: (finText.match(/应收\s*¥?\s*([\d,.]+)/) || [])[1],
});

// 2. 客服交付
const cs = await taskSpace("wxxm-r4-cs");
const page = (await cs.pages())[0];
await page.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await page.waitForTimeout(2300);
await lib.setViewport(page);
await page.evaluate(() => window.scrollTo(0, 0));
const rec = await lib.startRecorder(page, "flow-f", { fps: 3 });
await page.waitForTimeout(400);

const dl = await page.evaluate(() => {
  const b = [...document.querySelectorAll("button")].find((x) => /交付签收/.test((x.textContent || "").trim()) && !x.disabled);
  if (!b) return null; const r = b.getBoundingClientRect();
  return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
});
if (!dl) throw new Error("找不到交付按钮");
await page.mouse.click(dl.x, dl.y, { label: "点击交付签收" });
await page.waitForTimeout(1400);

let snap = await page.snapshot({ scope: "full_page" });
await page.click('input[placeholder="例如 张三"]', { label: "点击签收人" });
await page.keyboard.type("张伟", { delay: 20 });
await page.click('input[placeholder="仅数字"]', { label: "点击签收电话" });
await page.keyboard.type("13800001234", { delay: 20 });
await lib.shot(page, "A2-flowF-3-deliver-form");
step("填写签收信息", { receiver: "张伟", phone: "13800001234" });

const confirmAt = await page.evaluate(() => {
  const b = [...document.querySelectorAll("button")].find((x) => (x.textContent || "").trim() === "确认交付");
  if (!b) return null; const r = b.getBoundingClientRect();
  return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
});
if (!confirmAt) throw new Error("找不到确认交付按钮");
await page.mouse.click(confirmAt.x, confirmAt.y, { label: "确认交付" });
await page.waitForTimeout(3000);
const after = await lib.bodyText(page);
await lib.shot(page, "A3-flowF-4-delivered");
step("交付完成", { delivered: after.includes("已交付") });

// 3. 时间线
await page.click('loc=role:tab[name="时间线"]', { label: "查看时间线" });
await page.waitForTimeout(1500);
const tl = await lib.bodyText(page);
await lib.shot(page, "A4-flowF-5-timeline");
const events = (tl.match(/建单|开始检测|提交诊断|保修裁决|报价|确认|完成维修|质检|交付|签收/g) || []);
step("时间线", { events: [...new Set(events)] });

const checks = { delivered: after.includes("已交付"), timelineHasDelivery: /交付|签收/.test(tl) };
console.log("CHECKS", JSON.stringify(checks));
const recInfo = await rec.stop();
console.log("REC", JSON.stringify(recInfo));
await fs.writeFile("D:/wxxm/_logs/r4/flow-f.json", JSON.stringify({ orderId, checks, steps }, null, 2), "utf8");
console.log("RESULT", JSON.stringify({ checks }));
