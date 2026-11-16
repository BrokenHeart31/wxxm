// =============================================================================
// 01-flow-a-create-order.mjs —— 流程 A：客服新建维修工单
//
// 角色：cs01（客服，MAIN 总店）· 空间 B
// 步骤（全部真实鼠标点击 + 键盘输入）：
//   1 侧边栏 → 维修工单
//   2 新建维修单 → 新客户（姓名/手机号）
//   3 设备（品牌/型号/序列号/购买渠道/保修月数）→ 故障描述
//   4 建单 → 自动进入工单详情
//   5 断言：状态=已受理(10)、时间线出现"建单"、操作按钮出现"开始检测"
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const task = await taskSpace(5);
const page = (await task.pages())[0];
await page.cdp("Page.bringToFront").catch(() => {});

const seq = await lib.nextSeq("a");
const SN = `R4-E2E-A-${String(seq).padStart(4, "0")}`;
const steps = [];
const step = (name, extra = {}) => { steps.push({ step: name, ...extra }); console.log("STEP", name, JSON.stringify(extra)); };

// 0. 清场：整页进入工单列表，避免上一轮遗留的抽屉遮罩拦截点击
await page.goto("http://127.0.0.1:5174/orders");
await page.waitForTimeout(1500);
await lib.setViewport(page);
await page.keyboard.press("Escape").catch(() => {});
await page.waitForTimeout(300);

// 录屏必须在视口固定之后再开始：否则前几帧是旧窗口尺寸，编码会因尺寸不一致失败
const rec = await lib.startRecorder(page, "flow-a", { fps: 4 });

// 1. 侧边栏 → 维修工单
await page.click("loc=href:/orders", { label: "侧边栏点击维修工单" });
await page.waitForTimeout(1200);
await lib.setViewport(page);
await lib.shot(page, "30-flowA-1-orders-list");
step("进入维修工单列表", { url: await page.url() });

// 2. 新建维修单
await page.click("text=新建维修单", { label: "点击新建维修单" });
await page.waitForTimeout(900);
await page.click("text=新客户", { label: "选择新客户" });
await page.waitForTimeout(500);

let snap = await page.snapshot();
await lib.fillByLabel(page, snap, "客户姓名", "张伟");
await lib.fillByLabel(page, snap, "手机号", "13800001234");
step("录入新客户", { name: "张伟", phone: "13800001234" });

// 3. 设备
snap = await page.snapshot();
await lib.fillByLabel(page, snap, "品牌", "Apple");
await lib.fillByLabel(page, snap, "型号", "iPad Pro 11");
await lib.fillByLabel(page, snap, "序列号", SN);
await lib.fillByLabel(page, snap, "购买渠道", "直营店");
await lib.fillByLabel(page, snap, "保修月数", "24");
step("录入设备", { brand: "Apple", model: "iPad Pro 11", sn: SN });

// 4. 故障
snap = await page.snapshot();
await lib.fillByLabel(page, snap, "客户描述的故障现象", "屏幕右下角持续闪烁，触控偶尔失灵，重启后仍在。");
await lib.shot(page, "31-flowA-2-drawer-filled");
step("填写故障描述", {});

// 5. 建单
await page.click("text=建单", { label: "点击建单" });
await page.waitForTimeout(2500);
await lib.setViewport(page);
await lib.shot(page, "32-flowA-3-order-detail");
const url = await page.url();
const text = await lib.bodyText(page);
step("提交建单", { url });
step("详情页状态", { hasReceived: text.includes("已受理"), hasTimeline: text.includes("建单") });

// 记录工单号（详情页头部）
const orderNo = (text.match(/WX\d{14,}/) || [null])[0];
step("工单号", { orderNo });

// 6. 断言
const checks = {
  navigatedToDetail: /\/orders\/\d+/.test(url),
  statusReceived: text.includes("已受理"),
  hasDeviceSn: text.includes(SN),
  hasCustomer: text.includes("张伟"),
  hasStartDiagnosis: text.includes("开始检测"),
};
console.log("CHECKS", JSON.stringify(checks));
await fs.writeFile("D:/wxxm/_logs/r4/flow-a.json", JSON.stringify({ orderNo, url, checks, steps }, null, 2), "utf8");
const recInfo = await rec.stop();
console.log("REC", JSON.stringify(recInfo));
console.log("RESULT", JSON.stringify({ orderNo, url, checks }));
