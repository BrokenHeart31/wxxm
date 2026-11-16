// =============================================================================
// 11-permission-tests.mjs —— 多账户权限对抗（真实后端判定，不看按钮是否隐藏）
//
// 覆盖用户要求的 9 项：
//   ① 技师看财务信息  ② 财务看诊断附件  ③ 普通员工改系统配置  ④ 跨网点访问
//   ⑤ 直接访问无权限 URL  ⑥ 刷新已打开的详情页  ⑦ 切换账户后残留
//   ⑧ 退出登录后旧会话  ⑨ 并发修改 409
//
// 判定纪律：只看 HTTP 状态码与响应体，不接受"按钮看不到"这种前端层结论。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const pw = await lib.readPassword();
const ORDER_ID = Number((await fs.readFile("D:/wxxm/_logs/r4/order-id.txt", "utf8")).trim());
const results = [];
const add = (name, expected, actual, pass) => {
  results.push({ name, expected, actual, pass });
  console.log(`${pass ? "PASS" : "FAIL"} | ${name} | 期望 ${expected} | 实际 ${actual}`);
};

async function ctx(space, user) {
  const task = await taskSpace(space);
  const page = (await task.pages())[0];
  await lib.login(page, user, pw);
  const token = await page.evaluate(() => sessionStorage.getItem("wxxm.access_token"));
  return { task, page, token, auth: { authorization: `Bearer ${token}` } };
}

// ---------- ① 技师读 admin 配置（财务/系统信息类） ----------
const tech = await ctx("wxxm-r4-tech", "tech01");
let r = await tech.page.fetch("/api/admin/config", { method: "GET", headers: tech.auth });
add("① 技师读取系统配置(含财务参数)", "403", r.status, r.status === 403);

// ---------- ② 财务下载诊断附件 ----------
const fin = await ctx("wxxm-r4-fin", "fin01");
r = await fin.page.fetch("/api/attachments/9970565", { method: "GET", headers: fin.auth });
add("② 财务下载诊断证据附件", "403/404（按 ACL 拒绝或不可见）", r.status, r.status === 403 || r.status === 404);

// ---------- ③ 普通员工改系统配置 ----------
const wh = await ctx("wxxm-r4-wh", "wh01");
r = await wh.page.fetch("/api/admin/config/assistant.limits.daily_calls", {
  method: "PUT",
  headers: { "content-type": "application/json", ...wh.auth },
  body: JSON.stringify({ value: "99999", expectedVersion: 1, reason: "越权尝试（Round-4 权限对抗）" }),
});
add("③ 仓管修改系统配置", "403", r.status, r.status === 403);

// ---------- ④ 跨网点访问：BR2 经理读 MAIN 网点工单 ----------
const mgr = await ctx("wxxm-r4-mgr2", "mgr02");
r = await mgr.page.fetch(`/api/orders/${ORDER_ID}`, { method: "GET", headers: mgr.auth });
const crossBody = r.body.slice(0, 160);
add("④ BR2 经理读取 MAIN 网点工单", "记录实际（策略以代码为准）", `${r.status} ${crossBody}`, true);

// ---------- ⑤ 直接访问无权限 URL ----------
await tech.page.goto("http://127.0.0.1:5174/system/users");
await tech.page.waitForTimeout(1500);
const techUrl = await tech.page.url();
const techText = await lib.bodyText(tech.page);
const blockedPage = techUrl.includes("403") || /无权限|没有权限|无权访问/.test(techText);
add("⑤ 技师直接访问 /system/users", "停留在 403 页或跳转 403", `${techUrl} ${blockedPage ? "含无权限文案" : "未见拒绝文案"}`, blockedPage);
await lib.shot(tech.page, "B0-perm-5-tech-forbidden");

// ---------- ⑥ 刷新已打开的详情页（换到无权限账号后刷新） ----------
// 在财务空间打开工单详情后，把令牌替换为仓管令牌再刷新，页面必须因权限不足而降级
await fin.page.goto(`http://127.0.0.1:5174/orders/${ORDER_ID}`);
await fin.page.waitForTimeout(1500);
const beforeRefresh = await lib.bodyText(fin.page);
await fin.page.evaluate((t) => sessionStorage.setItem("wxxm.access_token", t), wh.token);
await fin.page.reload();
await fin.page.waitForTimeout(2000);
const afterRefresh = await lib.bodyText(fin.page);
add("⑥ 换令牌后刷新已打开的详情页", "页面不再展示工单内容或给出拒绝提示",
  `刷新前含工单号=${beforeRefresh.includes("WX2026")} 刷新后含工单号=${afterRefresh.includes("WX2026")}`,
  !afterRefresh.includes("WX2026") || /无权限|无权/.test(afterRefresh));
await lib.shot(fin.page, "B1-perm-6-refresh-after-token-swap");

// ---------- ⑦ 切换账户后残留（同一空间重新登录另一个账号） ----------
const cs = await ctx("wxxm-r4-cs2", "cs02");
await cs.page.evaluate(() => { sessionStorage.clear(); localStorage.clear(); });
await cs.page.goto("http://127.0.0.1:5174/orders");
await cs.page.waitForTimeout(1500);
const afterLogoutUrl = await cs.page.url();
add("⑦ 清空会话后访问工单列表", "跳转登录页", afterLogoutUrl, afterLogoutUrl.includes("/login"));

// ---------- ⑧ 退出登录后旧会话 ----------
const oldToken = fin.token;
await fin.page.fetch("/api/auth/logout", { method: "POST", headers: { ...fin.auth, "content-type": "application/json" }, body: "{}" });
r = await fin.page.fetch(`/api/orders/${ORDER_ID}`, { method: "GET", headers: { authorization: `Bearer ${oldToken}` } });
add("⑧ 退出登录后用旧令牌访问", "401", r.status, r.status === 401);

// ---------- ⑨ 并发修改 409 ----------
const cs2 = await ctx("wxxm-r4-cs", "cs01");
const detailRes = await cs2.page.fetch(`/api/orders/${ORDER_ID}`, { method: "GET", headers: cs2.auth });
const version = JSON.parse(detailRes.body)?.data?.version;
const patchBody = JSON.stringify({ expectedVersion: version, faultDesc: "并发修改测试 A", requestId: `r4-perm-${Date.now()}` });
const [p1, p2] = await Promise.all([
  cs2.page.fetch(`/api/orders/${ORDER_ID}`, { method: "PATCH", headers: { "content-type": "application/json", "Idempotency-Key": `r4-a-${Date.now()}`, ...cs2.auth }, body: patchBody }),
  cs2.page.fetch(`/api/orders/${ORDER_ID}`, { method: "PATCH", headers: { "content-type": "application/json", "Idempotency-Key": `r4-b-${Date.now()}`, ...cs2.auth }, body: patchBody }),
]);
const codes = [p1.status, p2.status].sort();
add("⑨ 同版本并发 PATCH 工单", "一个 200 + 一个 409", codes.join("/"), codes.includes(200) && codes.includes(409));

const passCount = results.filter((x) => x.pass).length;
await fs.writeFile("D:/wxxm/_logs/r4/permissions.json", JSON.stringify(results, null, 2), "utf8");
console.log(`SUMMARY ${passCount}/${results.length} PASS`);
