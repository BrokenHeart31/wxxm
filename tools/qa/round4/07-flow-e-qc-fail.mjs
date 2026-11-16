// =============================================================================
// 07-flow-e-qc-fail.mjs —— 流程 E（第 1 轮）：质检不通过 → 退回维修
//
// 角色：qc01（质检，qc:inspect / qc:return）· 工单 9991262（待质检）
// 真实操作：提交质检轮次（屏幕判不合格）→ 整单结论由服务端派生为不合格 →
//          执行"质检退回"→ 工单回到维修中(40)。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const orderId = Number((await fs.readFile("D:/wxxm/_logs/r4/order-id.txt", "utf8")).trim());
const pw = await lib.readPassword();
const steps = [];
const step = (n, o = {}) => { steps.push({ step: n, ...o }); console.log("STEP", n, JSON.stringify(o)); };

const task = await taskSpace("wxxm-r4-qc");
const page = (await task.pages())[0];
await lib.login(page, "qc01", pw);
await page.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await page.waitForTimeout(2200);
await lib.setViewport(page);
const rec = await lib.startRecorder(page, "flow-e1", { fps: 3 });

await page.click('loc=role:tab[name="质检与交付"]', { label: "切换到质检与交付" });
await page.waitForTimeout(1200);
await page.click("text=提交质检轮次", { label: "提交质检轮次" });
await page.waitForTimeout(1200);

const val = async (label, text) => {
  await page.click(`input[aria-label="${label}"]`, { label: `填写${label}` });
  await page.keyboard.type(text, { delay: 6 });
};
await val("外观实测值", "无划痕");
await val("功能实测值", "触控正常");
await val("电池实测值", "健康度 96%");
await val("屏幕实测值", "右下角仍有轻微闪烁");

// 屏幕判不合格（结论由服务端派生：任一不合格 → 整单不合格）
await page.selectOption('select[aria-label="屏幕结论"]', { label: "不合格" });
await page.waitForTimeout(300);
await page.click('input[aria-label="屏幕原因"]', { label: "填写屏幕原因" });
await page.keyboard.type("右下角背光闪烁未消除，需返修排线", { delay: 6 });
await lib.shot(page, "93-flowE-4-qc-fail-form");
step("填写质检明细", { screen: "不合格" });

await page.click("text=提交本轮质检", { label: "提交本轮质检" });
await page.waitForTimeout(2500);
const afterQc = await lib.bodyText(page);
step("提交质检", { hasFail: afterQc.includes("不合格") });
await lib.shot(page, "94-flowE-5-qc-round1-fail");

// 质检退回（50→40）
await page.evaluate(() => window.scrollTo(0, 0));
await page.waitForTimeout(400);
const returnAt = await page.evaluate(() => {
  const b = [...document.querySelectorAll("button")].find((x) => /质检退回|退回维修/.test((x.textContent || "").trim()));
  if (!b) return null; const r = b.getBoundingClientRect();
  return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2), txt: b.textContent.trim() };
});
step("退回按钮", returnAt ? { text: returnAt.txt } : {});
if (returnAt) {
  await page.mouse.click(returnAt.x, returnAt.y, { label: "点击质检退回" });
  await page.waitForTimeout(1200);
  const s2 = await page.snapshot({ scope: "full_page" });
  const ta = s2.match(/textarea \[ref=(\d+)\]/);
  if (ta) {
    await page.click(`@${ta[1]}`, { label: "点击退回原因" });
    await page.keyboard.type("屏幕背光仍有闪烁，退回维修重新压接排线并复测。", { delay: 6 });
  }
  const exec = s2.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "执行"/);
  if (exec) { await page.click(`@${exec[1]}`, { label: "确认质检退回" }); await page.waitForTimeout(2800); }
}
const afterReturn = await lib.bodyText(page);
step("退回维修", { inRepair: afterReturn.includes("维修中") });
await lib.shot(page, "95-flowE-6-returned-to-repair");

const checks = { qcRoundRecorded: afterQc.includes("不合格"), returnedToRepair: afterReturn.includes("维修中") };
console.log("CHECKS", JSON.stringify(checks));
const recInfo = await rec.stop();
console.log("REC", JSON.stringify(recInfo));
await fs.writeFile("D:/wxxm/_logs/r4/flow-e1.json", JSON.stringify({ orderId, checks, steps }, null, 2), "utf8");
console.log("RESULT", JSON.stringify({ checks }));
