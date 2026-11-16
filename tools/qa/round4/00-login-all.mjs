// =============================================================================
// 00-login-all.mjs —— 建立 8 个**相互隔离的浏览器空间**，各自用独立账号登录
//
// 为什么要多空间：EGO 的 TaskSpace 是独立浏览器上下文（独立 Cookie / LocalStorage /
// 独立窗口），这样"多账户"才是真的多账户，而不是复制同一个 token 冒充。
//
// 产出：_logs/r4/spaces.json（spaceId ↔ 账号 ↔ 角色 ↔ 网点），供后续 flow 脚本复用。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");

const pw = await lib.readPassword();

const ACCOUNTS = [
  { key: "A", space: "wxxm-r4-admin",  user: "admin",   role: "ADMIN 管理员",   branch: "MAIN 总店", shot: "10-space-A-admin" },
  { key: "B", space: "wxxm-r4-cs",     user: "cs01",    role: "CS 客服",        branch: "MAIN 总店", shot: "11-space-B-cs01" },
  { key: "C", space: "wxxm-r4-tech",   user: "tech01",  role: "TECH 技师",      branch: "MAIN 总店", shot: "12-space-C-tech01" },
  { key: "D", space: "wxxm-r4-qc",     user: "qc01",    role: "QC 质检",        branch: "MAIN 总店", shot: "13-space-D-qc01" },
  { key: "E", space: "wxxm-r4-fin",    user: "fin01",   role: "FIN 财务",       branch: "MAIN 总店", shot: "14-space-E-fin01" },
  { key: "F", space: "wxxm-r4-mgr2",   user: "mgr02",   role: "MGR 网点经理",   branch: "BR2 城东网点", shot: "15-space-F-mgr02" },
  { key: "G", space: "wxxm-r4-wh",     user: "wh01",    role: "WH 仓管",        branch: "MAIN 总店", shot: "16-space-G-wh01" },
  { key: "H", space: "wxxm-r4-cs2",    user: "cs02",    role: "CS 客服",        branch: "BR2 城东网点", shot: "17-space-H-cs02" },
];

const out = [];
for (const acc of ACCOUNTS) {
  const task = await taskSpace(acc.space);
  const pages = await task.pages();
  const page = pages[0] ?? (await task.newPage());
  await lib.login(page, acc.user, pw);
  const me = await page.evaluate(() => {
    try { return JSON.parse(localStorage.getItem("wxxm.auth") || "null"); } catch { return null; }
  }).catch(() => null);
  const cookies = await page.cdp("Network.getCookies", { urls: [lib.WEB] }).catch(() => null);
  await lib.shot(page, acc.shot);
  const rec = {
    key: acc.key, space: acc.space, spaceId: task.spaceId, page: page.label,
    user: acc.user, role: acc.role, branch: acc.branch,
    url: await page.url(), title: await page.title(),
    cookieNames: cookies ? cookies.cookies.map((c) => c.name) : [],
  };
  out.push(rec);
  console.log(JSON.stringify(rec));
}

await fs.mkdir("D:/wxxm/_logs/r4", { recursive: true });
await fs.writeFile("D:/wxxm/_logs/r4/spaces.json", JSON.stringify(out, null, 2), "utf8");
console.log("spaces.json written:", out.length);
