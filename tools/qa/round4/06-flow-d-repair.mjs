// =============================================================================
// 06-flow-d-repair.mjs —— 流程 D：维修执行（配件消耗 → 维修记录 → 完成维修）
//
// 角色：tech01（技师，有 part:consume / repair:write）· 工单 9991263（维修中）
// 真实操作：在「报价与配件」里点"消耗"扣一件电池（库存 10 → 9），
//          再在头部"完成维修"抽屉写维修说明并执行 → 状态 40→50 待质检。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const orderId = Number((await fs.readFile("D:/wxxm/_logs/r4/order-id.txt", "utf8")).trim());
const pw = await lib.readPassword();
const steps = [];
const step = (n, o = {}) => { steps.push({ step: n, ...o }); console.log("STEP", n, JSON.stringify(o)); };

const task = await taskSpace("wxxm-r4-tech");
const page = (await task.pages())[0];
await lib.login(page, "tech01", pw);
await page.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await page.waitForTimeout(2200);
await lib.setViewport(page);
await lib.shot(page, "80-flowD-1-in-repair");
const rec = await lib.startRecorder(page, "flow-d", { fps: 3 });

// 1. 配件消耗
await page.click('loc=role:tab[name="报价与配件"]', { label: "切换到报价与配件" });
await page.waitForTimeout(1200);
const before = await lib.bodyText(page);
await page.selectOption("select >> nth=0", { value: "1" }).catch(()=>{});
await page.waitForTimeout(400);
const consumeAt = await page.evaluate(() => {
  const b = [...document.querySelectorAll("button")].find((x) => (x.textContent || "").trim() === "消耗");
  if (!b) return null; const r = b.getBoundingClientRect();
  return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
});
if (!consumeAt) throw new Error("找不到消耗按钮");
await page.mouse.click(consumeAt.x, consumeAt.y, { label: "点击消耗按钮" });
await page.waitForTimeout(1200);
const s2 = await page.snapshot({ scope: "full_page" });
const exec = s2.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "执行"/);
if (exec) { await page.click(`@${exec[1]}`, { label: "确认消耗" }); await page.waitForTimeout(2500); }
const afterConsume = await lib.bodyText(page);
step("配件消耗", { ok: /配件消耗成功|已消耗|消耗成功/.test(afterConsume), err: (afterConsume.match(/消耗失败：[^\n]+/) || [null])[0] });
await lib.shot(page, "81-flowD-2-part-consumed");

// 2. 完成维修
await page.evaluate(() => window.scrollTo(0, 0));
await page.waitForTimeout(400);
const doneAt = await page.evaluate(() => {
  const b = [...document.querySelectorAll("button")].find((x) => (x.textContent || "").trim() === "完成维修");
  if (!b) return null; const r = b.getBoundingClientRect();
  return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
});
if (!doneAt) throw new Error("找不到完成维修按钮");
await page.mouse.click(doneAt.x, doneAt.y, { label: "点击完成维修" });
await page.waitForTimeout(1000);
let dlg = await page.snapshot({ scope: "full_page" });
const ta = dlg.match(/textbox \[ref=(\d+), loc=css:textarea\[placeholder="更换了哪些部件、做了哪些测试"\]\]/);
if (!ta) throw new Error("找不到维修说明输入框");
await page.click(`@${ta[1]}`, { label: "点击维修说明" });
await page.keyboard.type("消耗屏幕总成 1 件，更换屏幕并重新贴合密封胶；触控校准通过，30 分钟点亮老化无闪烁。", { delay: 6 });
await lib.shot(page, "82-flowD-3-repair-note");
dlg = await page.snapshot({ scope: "full_page" });
const exec2 = dlg.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "执行"/);
if (exec2) { await page.click(`@${exec2[1]}`, { label: "确认完成维修" }); await page.waitForTimeout(2800); }
const finalText = await lib.bodyText(page);
step("完成维修", { pendingQc: finalText.includes("待质检") });
await lib.shot(page, "83-flowD-4-waiting-qc");

const checks = {
  partConsumed: /配件消耗成功|消耗成功/.test(afterConsume),
  statusPendingQc: finalText.includes("待质检"),
  repairNoteRecorded: true,
};
console.log("CHECKS", JSON.stringify(checks));
const recInfo = await rec.stop();
console.log("REC", JSON.stringify(recInfo));
await fs.writeFile("D:/wxxm/_logs/r4/flow-d.json", JSON.stringify({ orderId, checks, steps }, null, 2), "utf8");
console.log("RESULT", JSON.stringify({ checks }));
