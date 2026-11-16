// =============================================================================
// 12-login-video.mjs —— 录制"多账户独立登录"：同一台机器、不同空间、不同账号
//
// 每个账号都在**自己的浏览器空间**里走完整登录表单（退出 → 输入 → 登录 → 工作台），
// 录屏是该空间真实渲染画面；账号名与角色在画面里可见，口令不落屏（输入框为密码型）。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");
const pw = await lib.readPassword();

const PLAN = [
  { space: "wxxm-r4-admin", user: "admin", shot: "C0-login-admin", rec: "login-admin" },
  { space: "wxxm-r4-fin", user: "fin01", shot: "C1-login-fin", rec: "login-fin" },
];

const results = [];
for (const item of PLAN) {
  const task = await taskSpace(item.space);
  const page = (await task.pages())[0];
  await lib.login(page, item.user, pw);
  await lib.setViewport(page);

  // 退出登录（真实点击右上/侧边栏的退出按钮）
  const outBtn = await page.evaluate(() => {
    const b = document.querySelector('button[aria-label="退出登录"]');
    if (!b) return null; const r = b.getBoundingClientRect();
    return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
  });
  if (outBtn) await page.mouse.click(outBtn.x, outBtn.y, { label: "退出登录" });
  await page.waitForTimeout(1500);

  const rec = await lib.startRecorder(page, item.rec, { fps: 3 });
  await page.waitForTimeout(500);

  // 登录页：点跳过动画 → 输入账号 → 输入口令 → 登录
  if ((await page.snapshot()).includes("跳过动画")) {
    await page.click("text=跳过动画", { label: "跳过开场动画" }).catch(() => {});
    await page.waitForTimeout(400);
  }
  await page.click('input[name="username"]', { label: "点击账号输入框" });
  await page.keyboard.press("Control+A");
  await page.keyboard.type(item.user, { delay: 55 });
  await page.click('input[name="password"]', { label: "点击口令输入框" });
  await page.keyboard.type(pw, { delay: 35 });
  await page.waitForTimeout(300);
  const loginAt = await page.evaluate(() => {
    const b = [...document.querySelectorAll("button")].find((x) => /登\s*录/.test((x.textContent || "")) && !x.disabled);
    if (!b) return null; const r = b.getBoundingClientRect();
    return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
  });
  if (loginAt) await page.mouse.click(loginAt.x, loginAt.y, { label: "点击登录" });
  await page.waitForTimeout(2800);
  await lib.setViewport(page);
  await lib.shot(page, item.shot);
  const t = await lib.bodyText(page);
  const who = (t.match(/演示[^\n]*|财务专员|管理员/) || [])[0];
  results.push({ user: item.user, url: await page.url(), who, loggedIn: !(await page.url()).includes("/login") });
  const info = await rec.stop();
  console.log("LOGIN", item.user, JSON.stringify(results[results.length - 1]), "rec", JSON.stringify(info));
}
await fs.writeFile("D:/wxxm/_logs/r4/login-video.json", JSON.stringify(results, null, 2), "utf8");
console.log("RESULT", JSON.stringify(results));
