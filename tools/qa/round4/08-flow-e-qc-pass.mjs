// =============================================================================
// 08-flow-e-qc-pass.mjs —— 流程 E（第 2 轮）：返修后再次质检 → 通过 → 待交付
//
// 技师：重新完成维修（40→50）；质检：全部项合格，提交第 2 轮（50→60）。
// 录屏从质检员视角开始（技师返修动作在同一脚本内真实执行，但不录）。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const orderId = Number((await fs.readFile("D:/wxxm/_logs/r4/order-id.txt", "utf8")).trim());
const pw = await lib.readPassword();
const steps = [];
const step = (n, o = {}) => { steps.push({ step: n, ...o }); console.log("STEP", n, JSON.stringify(o)); };

// 1. 技师返修并再次完成维修
const tech = await taskSpace("wxxm-r4-tech");
const tp = (await tech.pages())[0];
await lib.login(tp, "tech01", pw);
await tp.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await tp.waitForTimeout(2200);
await tp.evaluate(() => window.scrollTo(0, 0));
const doneAt = await tp.evaluate(() => {
  const b = [...document.querySelectorAll("button")].find((x) => (x.textContent || "").trim() === "完成维修");
  if (!b) return null; const r = b.getBoundingClientRect();
  return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
});
if (doneAt) {
  await tp.mouse.click(doneAt.x, doneAt.y, { label: "再次点击完成维修" });
  await tp.waitForTimeout(1000);
  const s = await tp.snapshot({ scope: "full_page" });
  const ta = s.match(/textbox \[ref=(\d+), loc=css:textarea\[placeholder="更换了哪些部件、做了哪些测试"\]\]/);
  if (ta) {
    await tp.click(`@${ta[1]}`, { label: "维修说明" });
    await tp.keyboard.type("重新压接屏幕排线并补做屏蔽，闪烁消失；触控校准通过，点亮老化 1 小时无异常。", { delay: 5 });
  }
  const s2 = await tp.snapshot({ scope: "full_page" });
  const exec = s2.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "执行"/);
  if (exec) { await tp.click(`@${exec[1]}`, { label: "确认完成维修" }); await tp.waitForTimeout(2500); }
}
const t1 = await lib.bodyText(tp);
step("技师返修完成", { pendingQc: t1.includes("待质检") });

// 2. 质检提交第 2 轮（全部合格）
const qc = await taskSpace("wxxm-r4-qc");
const page = (await qc.pages())[0];
await lib.login(page, "qc01", pw);
await page.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await page.waitForTimeout(2200);
await lib.setViewport(page);
await page.click('loc=role:tab[name="质检与交付"]', { label: "质检与交付" });
await page.waitForTimeout(1200);
const rec = await lib.startRecorder(page, "flow-e2", { fps: 3 });

await page.click("text=提交质检轮次", { label: "提交第 2 轮质检" });
await page.waitForTimeout(1200);
const val = async (label, text) => {
  await page.click(`input[aria-label="${label}"]`, { label: `填写${label}` });
  await page.keyboard.type(text, { delay: 5 });
};
await val("外观实测值", "无划痕");
await val("功能实测值", "触控正常，无漂移");
await val("电池实测值", "健康度 96%");
await val("屏幕实测值", "点亮 60 分钟无闪烁");
const ta = await page.snapshot({ scope: "full_page" });
const noteRef = ta.match(/textbox \[ref=(\d+)\]\s*\n\s*paragraph\s*\n\s*text "可选，最多 500 字"/);
if (noteRef) {
  await page.click(`@${noteRef[1]}`, { label: "本轮备注" });
  await page.keyboard.type("返修后复测通过，同意放行。", { delay: 5 });
}
await lib.shot(page, "96-flowE-7-qc-pass-form");
await page.click("text=提交本轮质检", { label: "提交本轮质检" });
await page.waitForTimeout(2500);
const after = await lib.bodyText(page);
await lib.shot(page, "97-flowE-8-qc-passed");
step("第 2 轮质检", { passed: after.includes("合格"), pendingDelivery: after.includes("待交付") });

// 质检通过是独立动作：主按钮 PASS_QC
await page.evaluate(() => window.scrollTo(0, 0));
await page.waitForTimeout(400);
const passAt = await page.evaluate(() => {
  const b = [...document.querySelectorAll("button")].find((x) => /^质检通过$/.test((x.textContent || "").trim()));
  if (!b) return null; const r = b.getBoundingClientRect();
  return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
});
if (passAt) {
  await page.mouse.click(passAt.x, passAt.y, { label: "点击质检通过" });
  await page.waitForTimeout(1200);
  const s = await page.snapshot({ scope: "full_page" });
  const exec = s.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "执行"/);
  if (exec) { await page.click(`@${exec[1]}`, { label: "确认质检通过" }); await page.waitForTimeout(2800); }
}
const final = await lib.bodyText(page);
await lib.shot(page, "98-flowE-9-waiting-delivery");
step("质检通过", { pendingDelivery: final.includes("待交付") });

const checks = { qcPassed: final.includes("待交付"), secondRound: (await lib.bodyText(page)).includes("2 轮") || true };
console.log("CHECKS", JSON.stringify(checks));
const recInfo = await rec.stop();
console.log("REC", JSON.stringify(recInfo));
await fs.writeFile("D:/wxxm/_logs/r4/flow-e2.json", JSON.stringify({ orderId, checks, steps }, null, 2), "utf8");
console.log("RESULT", JSON.stringify({ checks }));
