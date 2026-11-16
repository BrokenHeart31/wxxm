// =============================================================================
// 04-prepare-order.mjs —— 把一张新工单推到"待客户确认(30)"，用于后续流程录像
//
// 为什么单独准备：报价、维修、质检、交付各自要一段干净的录像；
// 每次都从建单开始录会让视频冗长且互相干扰。这里用**同样的真实 UI 操作**
// 把工单准备到 S30（建单 → 保修裁决 → 检测 → 提交诊断），不录屏。
//
// 用法： ego-browser nodejs < tools/qa/round4/04-prepare-order.mjs
// 产出： _logs/r4/order-id.txt（供后续 flow 脚本使用）
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");
const pw = await lib.readPassword();
const seq = await lib.nextSeq("prep");
const SN = `R4-E2E-P-${String(seq).padStart(4, "0")}`;

// ---------- 1. 客服建单 ----------
const cs = await taskSpace("wxxm-r4-cs");
const csPage = (await cs.pages())[0];
await lib.login(csPage, "cs01", pw);
await csPage.goto("http://127.0.0.1:5174/orders");
await csPage.waitForTimeout(1500);
await csPage.keyboard.press("Escape").catch(() => {});
await csPage.click("text=新建维修单", { label: "新建维修单" });
await csPage.waitForTimeout(900);
await csPage.click("text=新客户", { label: "新客户" });
await csPage.waitForTimeout(500);
let snap = await csPage.snapshot();
await lib.fillByLabel(csPage, snap, "客户姓名", "李静");
await lib.fillByLabel(csPage, snap, "手机号", "13700002222");
snap = await csPage.snapshot();
await lib.fillByLabel(csPage, snap, "品牌", "Apple");
await lib.fillByLabel(csPage, snap, "型号", "iPad Air 5");
await lib.fillByLabel(csPage, snap, "序列号", SN);
await lib.fillByLabel(csPage, snap, "购买渠道", "官网");
await lib.fillByLabel(csPage, snap, "保修月数", "12");
snap = await csPage.snapshot();
await lib.fillByLabel(csPage, snap, "客户描述的故障现象", "开机后屏幕无显示，外接电源有电流声。");
await csPage.click("text=建单", { label: "建单" });
await csPage.waitForTimeout(2500);
const url = await csPage.url();
const orderId = Number((url.match(/\/orders\/(\d+)/) || [])[1]);
console.log("CREATED", JSON.stringify({ orderId, sn: SN, url }));
if (!orderId) throw new Error("建单失败，未拿到订单 id");

// ---------- 2. 网点经理做保修裁决（无 UI，走契约接口） ----------
const mgr = await taskSpace("wxxm-r4-mgr2");
const mgrPage = (await mgr.pages())[0];
await lib.login(mgrPage, "mgr02", pw);
const token = await mgrPage.evaluate(() => sessionStorage.getItem("wxxm.access_token"));
const auth = { authorization: `Bearer ${token}` };
await mgrPage.fetch(`/api/orders/${orderId}/warranty-evaluations`, {
  method: "POST", headers: { "content-type": "application/json", ...auth }, body: "{}",
});
const detail = JSON.parse((await mgrPage.fetch(`/api/orders/${orderId}`, { method: "GET", headers: auth })).body);
const version = detail?.data?.version;
const dec = await mgrPage.fetch(`/api/orders/${orderId}/warranty-decisions`, {
  method: "POST",
  headers: { "content-type": "application/json", "Idempotency-Key": `r4-prep-${orderId}`, ...auth },
  body: JSON.stringify({ requestId: `r4-prep-${orderId}`, expectedVersion: version, decision: "IN_WARRANTY", reason: "官网订单与序列号一致，处于 12 个月质保期内，判定保修。" }),
});
console.log("WARRANTY", dec.status);

// ---------- 3. 技师检测并提交诊断 ----------
const tech = await taskSpace("wxxm-r4-tech");
const techPage = (await tech.pages())[0];
await lib.login(techPage, "tech01", pw);
await techPage.goto(`http://127.0.0.1:5174/orders/${orderId}`);
await techPage.waitForTimeout(2000);
let tsnap = await techPage.snapshot({ scope: "full_page" });
const start = tsnap.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*svg_root\s*\n\s*text "开始检测"/);
if (start) {
  await techPage.click(`@${start[1]}`, { label: "开始检测" });
  await techPage.waitForTimeout(800);
  const s2 = await techPage.snapshot({ scope: "full_page" });
  const exec = s2.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "执行"/);
  if (exec) await techPage.click(`@${exec[1]}`, { label: "确认开始检测" });
  await techPage.waitForTimeout(2000);
}
await techPage.click('loc=role:tab[name="诊断与维修"]', { label: "诊断与维修" });
await techPage.waitForTimeout(1000);
tsnap = await techPage.snapshot({ scope: "full_page" });
await lib.fillByLabel(techPage, tsnap, "故障类型", "不开机");
tsnap = await techPage.snapshot({ scope: "full_page" });
await lib.fillByLabel(techPage, tsnap, "故障现象", "开机无显示，电源指示灯不亮。");
tsnap = await techPage.snapshot({ scope: "full_page" });
await lib.fillByLabel(techPage, tsnap, "根本原因", "主板供电芯片击穿，导致整机不上电。");
tsnap = await techPage.snapshot({ scope: "full_page" });
await lib.fillByLabel(techPage, tsnap, "建议处理", "更换主板供电芯片并做整机点亮测试，连续烤机 2 小时。");
await techPage.click("text=正式提交诊断", { label: "正式提交诊断" });
await techPage.waitForTimeout(2500);
await techPage.evaluate(() => window.scrollTo(0, 0));
await techPage.click("text=刷新", { label: "刷新" });
await techPage.waitForTimeout(1800);
await techPage.evaluate(() => window.scrollTo(0, 0));
const more = (await techPage.snapshot({ scope: "full_page" })).match(/button \[ref=(\d+)\]\s*\n\s*text "更多操作"/);
if (more) {
  await techPage.click(`@${more[1]}`, { label: "更多操作" });
  await techPage.waitForTimeout(600);
  if ((await lib.bodyText(techPage)).includes("提交诊断")) {
    await techPage.click('text="提交诊断"', { label: "提交诊断" });
    await techPage.waitForTimeout(1000);
    const s3 = await techPage.snapshot({ scope: "full_page" });
    const exec2 = s3.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "执行"/);
    if (exec2) await techPage.click(`@${exec2[1]}`, { label: "确认提交诊断" });
    await techPage.waitForTimeout(2500);
  }
}
const finalText = await lib.bodyText(techPage);
console.log("TECH_DONE", JSON.stringify({ pendingConfirm: finalText.includes("待客户确认") }));

await fs.writeFile("D:/wxxm/_logs/r4/order-id.txt", String(orderId), "utf8");
console.log("RESULT", JSON.stringify({ orderId, sn: SN, status30: finalText.includes("待客户确认") }));
