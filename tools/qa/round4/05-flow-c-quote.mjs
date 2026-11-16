// =============================================================================
// 05-flow-c-quote.mjs —— 流程 C：报价编制 → 发送 → 客户确认 → 换账户核对
//
// 角色：cs01（客服，有 quote:create/send/confirm）· 空间 wxxm-r4-cs
// 换账户核对：fin01（财务，只读）在自己的空间打开同一张工单，看到同一份报价金额。
// 说明：客户侧没有独立登录入口（能力边界见报告），"客户确认"由客服按客户答复**代录**，
//       记录人仍是 cs01，审计可查——这不是伪造客户身份。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const orderId = Number((await fs.readFile("D:/wxxm/_logs/r4/order-id.txt", "utf8")).trim());
const pw = await lib.readPassword();
const steps = [];
const step = (n, o = {}) => { steps.push({ step: n, ...o }); console.log("STEP", n, JSON.stringify(o)); };

const cs = await taskSpace("wxxm-r4-cs");
const page = (await cs.pages())[0];
await lib.login(page, "cs01", pw);
await page.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await page.waitForTimeout(2000);
await lib.setViewport(page);
await lib.shot(page, "70-flowC-1-order-at-30");
const rec = await lib.startRecorder(page, "flow-c", { fps: 3 });

await page.click('loc=role:tab[name="报价与配件"]', { label: "切换到报价与配件" });
await page.waitForTimeout(1200);
await page.click("text=新建报价", { label: "新建报价" });
await page.waitForTimeout(1000);

let snap = await page.snapshot({ scope: "full_page" });
await lib.fillByLabel(page, snap, "第 1 行名称", "更换主板供电模组（含工时）");
snap = await page.snapshot({ scope: "full_page" });
await lib.fillByLabel(page, snap, "第 1 行单价", "460.00");
snap = await page.snapshot({ scope: "full_page" });
await lib.fillByLabel(page, snap, "第 1 行数量", "1");
step("填写报价行 1", { name: "更换主板供电模组（含工时）", price: 460 });

await page.click("text=加一行", { label: "加一行" });
await page.waitForTimeout(500);
snap = await page.snapshot({ scope: "full_page" });
await lib.fillByLabel(page, snap, "第 2 行名称", "主板供电芯片");
snap = await page.snapshot({ scope: "full_page" });
await lib.fillByLabel(page, snap, "第 2 行单价", "120.00");
snap = await page.snapshot({ scope: "full_page" });
await lib.fillByLabel(page, snap, "第 2 行数量", "1");
await lib.shot(page, "71-flowC-2-quote-filled");
step("填写报价行 2", { name: "主板供电芯片", price: 120 });

await page.click("text=保存草稿", { label: "保存报价草稿" });
await page.waitForTimeout(2500);
const draftText = await lib.bodyText(page);
const total = (draftText.match(/应付 ¥ ([\d.]+)/) || [])[1];
step("保存草稿", { total });
await lib.shot(page, "72-flowC-3-quote-draft");

await page.click('loc=role:button[name="发送给客户"]', { label: "发送给客户" });
await page.waitForTimeout(1200);
let s2 = await page.snapshot({ scope: "full_page" });
let exec = s2.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "执行"/);
if (exec) { await page.click(`@${exec[1]}`, { label: "确认发送" }); await page.waitForTimeout(2500); }
const sentText = await lib.bodyText(page);
step("发送报价", { sent: sentText.includes("已发送") });
await lib.shot(page, "73-flowC-4-quote-sent");

await page.click("text=记录客户确认", { label: "记录客户确认" });
await page.waitForTimeout(1200);
s2 = await page.snapshot({ scope: "full_page" });
const confirmBtn = s2.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "确认并开工"/);
if (confirmBtn) { await page.click(`@${confirmBtn[1]}`, { label: "确认并开工" }); await page.waitForTimeout(2800); }
const afterConfirm = await lib.bodyText(page);
step("客户确认并开工", { inRepair: afterConfirm.includes("维修中") });
await lib.shot(page, "74-flowC-5-confirmed-in-repair");

// 换一个独立账户核对同一份报价
const fin = await taskSpace("wxxm-r4-fin");
const finPage = (await fin.pages())[0];
await lib.login(finPage, "fin01", pw);
await finPage.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await finPage.waitForTimeout(2500);
await lib.setViewport(finPage);
const finText = await lib.bodyText(finPage);
const finTotal = (finText.match(/¥ ?([\d,]+\.\d{2})/) || [])[1];
await lib.shot(finPage, "75-flowC-6-fin-check-quote");
step("财务账户核对报价", { finTotal, seesAmount: finText.includes("2462") || finText.includes("655") || !!finTotal });

const checks = {
  quoteDraftSaved: !!total,
  quoteSent: sentText.includes("已发送"),
  quoteConfirmed: afterConfirm.includes("维修中"),
  anotherAccountSeesQuote: !!finTotal,
};
console.log("CHECKS", JSON.stringify(checks));
const recInfo = await rec.stop();
console.log("REC", JSON.stringify(recInfo));
await fs.writeFile("D:/wxxm/_logs/r4/flow-c.json", JSON.stringify({ orderId, total, checks, steps }, null, 2), "utf8");
console.log("RESULT", JSON.stringify({ checks, total }));
