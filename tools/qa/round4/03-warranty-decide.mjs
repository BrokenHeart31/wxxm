// =============================================================================
// 03-warranty-decide.mjs —— 保修评估 + 人工裁决（当前版本**无 UI**，走契约接口）
//
// 为什么单独一个脚本：
//   实测发现「保修判定」在前端只有展示、没有操作入口（R120 记录）。
//   但状态机明确要求"保修未定不得提交诊断/不得确认报价"，这是正确的业务约束，
//   所以这里由**有 order:waiver 权限的网点经理（mgr02）**在**自己的浏览器会话**里
//   调用 `POST /api/orders/{id}/warranty-evaluations` 与 `/warranty-decisions`。
//   调用发生在页面上下文（page.fetch），带的就是该会话的真实令牌，不复制 token、不伪造身份。
//
// 用法： ego-browser nodejs < tools/qa/round4/03-warranty-decide.mjs
//        订单 id 通过 _logs/r4/order-id.txt 传入
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const orderId = Number((await fs.readFile("D:/wxxm/_logs/r4/order-id.txt", "utf8")).trim());
const pw = await lib.readPassword();

const task = await taskSpace("wxxm-r4-mgr2");
const page = (await task.pages())[0];
const url = await lib.login(page, "mgr02", pw);
console.log("LOGIN", JSON.stringify({ space: task.spaceId, url }));

// 取本会话令牌：令牌在 sessionStorage（ADR-0048），页面 fetch 不会自动带 Authorization，
// 因此显式附加——用的是**这个空间自己的**令牌，不跨账号借用。
const token = await page.evaluate(() => sessionStorage.getItem("wxxm.access_token"));
const auth = { authorization: `Bearer ${token}` };
console.log("TOKEN_LEN", token ? token.length : 0);

// 1) 评估（只算不判）
const evalRes = await page.fetch(`/api/orders/${orderId}/warranty-evaluations`, {
  method: "POST",
  headers: { "content-type": "application/json", ...auth },
  body: JSON.stringify({}),
});
console.log("EVAL", evalRes.status, evalRes.body.slice(0, 400));

// 2) 人工裁决（IN_WARRANTY=1）
const orderRes = await page.fetch(`/api/orders/${orderId}`, { method: "GET", headers: auth });
const detail = JSON.parse(orderRes.body);
const version = detail?.data?.version ?? detail?.data?.order?.version;
console.log("ORDER_VERSION", version);

const decisionRes = await page.fetch(`/api/orders/${orderId}/warranty-decisions`, {
  method: "POST",
  headers: { "content-type": "application/json", "Idempotency-Key": `r4-warranty-${orderId}-${Date.now()}`, ...auth },
  body: JSON.stringify({
    requestId: `r4-warranty-${orderId}`,
    expectedVersion: version,
    decision: "IN_WARRANTY",
    reason: "购机发票与序列号一致，故障发生在 24 个月质保期内，判定整机保修。",
  }),
});
console.log("DECIDE", decisionRes.status, decisionRes.body.slice(0, 400));

await lib.setViewport(page);
await lib.shot(page, "57-warranty-decided-by-mgr");
await fs.writeFile("D:/wxxm/_logs/r4/warranty.json", JSON.stringify({
  orderId, eval: { status: evalRes.status, body: evalRes.body }, decide: { status: decisionRes.status, body: decisionRes.body },
}, null, 2), "utf8");
console.log("RESULT", JSON.stringify({ orderId, evalStatus: evalRes.status, decideStatus: decisionRes.status }));
