// =============================================================================
// 13-responsive.mjs —— 桌面端四档分辨率布局检查（1920×1080 / 1600×900 / 1440×900 / 1366×768）
//
// 判定项：横向溢出（scrollWidth > clientWidth）、关键按钮是否被遮挡、抽屉/弹窗是否超出视口。
// 只用浏览器自己的布局数据判定，不靠肉眼。
// =============================================================================
const lib = await import("file:///D:/wxxm/tools/qa/round4/lib.mjs");
const fs = await import("node:fs/promises");
const pw = await lib.readPassword();

const SIZES = [
  { w: 1920, h: 1080, tag: "1920x1080" },
  { w: 1600, h: 900, tag: "1600x900" },
  { w: 1440, h: 900, tag: "1440x900" },
  { w: 1366, h: 768, tag: "1366x768" },
];

const task = await taskSpace("wxxm-r4-cs");
const page = (await task.pages())[0];
await lib.login(page, "cs01", pw);

const rows = [];
for (const size of SIZES) {
  await page.goto("http://127.0.0.1:5174/orders");
  await page.waitForSelector("table", { timeout: 20000 }).catch(() => {});
  await lib.setViewport(page, size.w, size.h);
  await page.waitForTimeout(900);
  const m = await page.evaluate(() => {
    const de = document.documentElement;
    const overflowX = de.scrollWidth - de.clientWidth;
    const btn = [...document.querySelectorAll("button")].find((b) => (b.textContent || "").includes("新建维修单"));
    let btnOk = null;
    if (btn) {
      const r = btn.getBoundingClientRect();
      btnOk = r.right <= window.innerWidth + 1 && r.bottom <= window.innerHeight + 1 && r.width > 20;
    }
    return { overflowX, btnOk, innerW: window.innerWidth, innerH: window.innerHeight, scrollW: de.scrollWidth };
  });
  await lib.shot(page, `D0-responsive-${size.tag}-orders`);

  // 打开新建抽屉，看是否超出视口
  await page.click("text=新建维修单", { label: "打开新建抽屉" });
  await page.waitForTimeout(1000);
  const d = await page.evaluate(() => {
    const drawer = [...document.querySelectorAll("aside, [role=dialog], .drawer")].map((e) => e.getBoundingClientRect())
      .sort((a, b) => b.width * b.height - a.width * a.height)[0];
    return drawer ? { right: Math.round(drawer.right), bottom: Math.round(drawer.bottom), w: Math.round(drawer.width), innerW: window.innerWidth, innerH: window.innerHeight } : null;
  });
  await lib.shot(page, `D1-responsive-${size.tag}-drawer`);
  await page.keyboard.press("Escape");
  await page.waitForTimeout(500);

  rows.push({ size: size.tag, overflowX: m.overflowX, primaryButtonVisible: m.btnOk, drawer: d,
    pass: m.overflowX <= 0 && m.btnOk === true && (!d || (d.right <= m.innerW + 1 && d.bottom <= m.innerH + 1)) });
  console.log(size.tag, JSON.stringify(rows[rows.length - 1]));
}

await fs.writeFile("D:/wxxm/_logs/r4/responsive.json", JSON.stringify(rows, null, 2), "utf8");
console.log("SUMMARY", rows.filter((r) => r.pass).length + "/" + rows.length);
