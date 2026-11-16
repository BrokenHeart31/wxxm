// =============================================================================
// lib.mjs —— Round-4 EGO 桌面端验收的公共动作库
//
// 只封装"机械动作"（登录、设视口、截图、等状态），不封装业务流程：
// 每一步业务操作都必须在 flow 脚本里显式写出点击目标，便于逐条核对"是否真的点了"。
//
// 约定：
//   · 视口在**每次导航之后**重新设置（CDP override 会随整页导航失效，这是实测踩到的坑）；
//   · 口令从 _logs/r4/.devpass 读取，脚本与日志都不打印口令；
//   · 截图统一落 docs/qa/round-4/screenshots/，文件名带序号，便于报告引用。
// =============================================================================
import fs from "node:fs/promises";

export const WEB = "http://127.0.0.1:5174";
export const SHOT_DIR = "D:/wxxm/docs/qa/round-4/screenshots";

export async function readPassword() {
  return (await fs.readFile("D:/wxxm/_logs/r4/.devpass", "utf8")).trim();
}

export async function setViewport(page, width = 1920, height = 1080) {
  await page.cdp("Emulation.setDeviceMetricsOverride", {
    width, height, deviceScaleFactor: 1, mobile: false,
  });
  await page.waitForTimeout(250);
}

export async function shot(page, name) {
  const path = `${SHOT_DIR}/${name}.png`;
  await page.screenshot({ path });
  return path;
}

/**
 * 真实输入：先点输入框，再敲键盘。
 * 为什么不用 fill()：本项目登录框是自定义输入组件，实测 fill 后 v-model 不更新、
 * 登录按钮仍 disabled；必须走"点击 + 键盘输入"才等价于真人操作。
 */
export async function typeInto(page, selector, text, label) {
  await page.click(selector, { label });
  await page.keyboard.press("Control+A");
  await page.keyboard.type(text, { delay: 12 });
  await page.waitForTimeout(120);
}

export async function login(page, username, password, { width = 1920, height = 1080 } = {}) {
  await page.goto(`${WEB}/login`);
  await page.waitForTimeout(1200);
  // 已登录的会话访问 /login 会被路由重定向回工作台：这时直接复用，不重复登录。
  const url = await page.url();
  if (!url.includes("/login")) {
    await setViewport(page, width, height);
    return { url, reused: true };
  }
  await page.waitForSelector('input[name="username"]', { timeout: 30000 });
  await setViewport(page, width, height);
  // 开场动画会遮挡表单，先点"跳过动画"（存在才点）
  const snap = await page.snapshot();
  if (snap.includes("跳过动画")) {
    await page.click("text=跳过动画", { label: "跳过开场动画" }).catch(() => {});
    await page.waitForTimeout(300);
  }
  await typeInto(page, 'input[name="username"]', username, `输入账号 ${username}`);
  await typeInto(page, 'input[name="password"]', password, "输入登录口令");
  const btn = page.click("text=登录", { label: "点击登录" });
  await btn.catch(async () => {
    // 兜底：按表单里的按钮位置点（ref 会随快照变化）
    const snap2 = await page.snapshot();
    const m = snap2.match(/button \[ref=(\d+)\]\s*\n\s*canvas\s*\n\s*text "登录"/);
    if (m) await page.click(`@${m[1]}`, { label: "点击登录" });
    else throw new Error("找不到登录按钮");
  });
  await page.waitForTimeout(2500);
  // 登录是 SPA 内部跳转，视口通常仍在；但为稳妥再设一次
  await setViewport(page, width, height);
  return page.url();
}

/** 顶部当前登录人（用于证明"这个空间是谁"）。 */
export async function currentUser(page) {
  return page.evaluate(() => {
    const el = [...document.querySelectorAll("*")].find(
      (n) => n.children.length === 0 && /演示|专员|客服|技师|质检|经理|仓管|管理员/.test(n.textContent || ""),
    );
    return el ? el.textContent.trim() : null;
  });
}

export function log(...args) {
  console.log(...args);
}

/**
 * 从快照文本里，按"标签 → 输入框"定位 ref。
 * 依赖的是快照本身的可读结构（label 的 text 节点后紧跟 textbox/textarea ref），
 * 不往页面里塞任何测试专用属性——保证被测 DOM 与真人看到的一致。
 */
export function refForLabel(snap, label) {
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  // 允许标签带后缀说明（如「故障现象（可带入结构图候选方向）」），但要求从标签开头匹配
  const re = new RegExp(`text "${escaped}[^"]*"[\\s\\S]{0,400}?(textbox|searchbox|combobox) \\[ref=(\\d+)`);
  const m = snap.match(re);
  return m ? m[2] : null;
}

export async function fillByLabel(page, snap, label, value, { delay = 10 } = {}) {
  const ref = refForLabel(snap, label);
  if (!ref) throw new Error(`快照里找不到字段「${label}」`);
  await page.click(`@${ref}`, { label: `点击${label}` });
  await page.keyboard.press("Control+A");
  await page.keyboard.type(value, { delay });
  await page.waitForTimeout(80);
  return ref;
}

/** 轮询页面文本，直到出现/消失（用于等状态变化，而不是硬等固定秒数）。 */
export async function waitForText(page, text, { timeout = 20000, gone = false } = {}) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const t = await page.evaluate(() => document.body.innerText);
    if (gone ? !t.includes(text) : t.includes(text)) return true;
    await page.waitForTimeout(300);
  }
  throw new Error(`等待文本「${text}」${gone ? "消失" : "出现"}超时`);
}

/** 页面正文快照（用于报告与断言，不含交互 ref）。 */
export async function bodyText(page) {
  return page.evaluate(() => document.body.innerText);
}

/**
 * 取一个自增序号，用于生成不重复的测试 SN。
 * 为什么需要：同一 SN 第二次建单会被"一机一单"正确拦成 409，
 * 所以每次（含录屏重跑）都必须用新 SN，否则测的就不是建单而是冲突提示。
 */
export async function nextSeq(key) {
  const file = `D:/wxxm/_logs/r4/seq-${key}.txt`;
  let n = 1;
  try { n = Number((await fs.readFile(file, "utf8")).trim() || "1"); } catch {}
  await fs.writeFile(file, String(n + 1), "utf8");
  return n;
}

/**
 * 定时帧捕获录像（真实浏览器画面）。
 *
 * 为什么不用系统级 gdigrab：ego lite 0.6.3.12 在本机把 8 个空间托管在**一个**
 * "Spaces" 面板窗口里，页面本身渲染在面板的缩略图表面上；桌面录屏只能拍到面板
 * 与缩略图，拍不到全尺寸页面（实测见 docs/qa/round-4/browser-errors.md）。
 * 因此录屏改为对**该 Page 的真实渲染结果**做定频抓帧，再用 ffmpeg 编码成 mp4；
 * 帧来自浏览器真实输出，不是后期合成，也不是把静态截图拼成"假操作"。
 */
export async function startRecorder(page, name, { fps = 4 } = {}) {
  const dir = `D:/wxxm/_logs/r4/frames/${name}`;
  await fs.mkdir(dir, { recursive: true });
  let i = 0;
  let busy = false;
  let stopped = false;
  const tick = async () => {
    if (busy || stopped) return;
    busy = true;
    try {
      await page.screenshot({ path: `${dir}/f${String(i).padStart(5, "0")}.png` });
      i++;
    } catch { /* 页面瞬时不可截时跳过这一帧，不伪造 */ }
    busy = false;
  };
  const startedAt = Date.now();
  const timer = setInterval(tick, Math.round(1000 / fps));
  return {
    dir,
    get frames() { return i; },
    async stop() {
      stopped = true;
      clearInterval(timer);
      await new Promise((r) => setTimeout(r, 200));
      const elapsed = (Date.now() - startedAt) / 1000;
      // 真实回放帧率 = 实际抓到的帧数 / 实际耗时：这样视频时长与真机操作耗时一致，
      // 不会因为抓帧偶发变慢而让画面"快进"。
      const realFps = Math.max(1, Math.round((i / elapsed) * 100) / 100);
      return { dir, frames: i, elapsed: Math.round(elapsed * 10) / 10, fps: realFps };
    },
  };
}
