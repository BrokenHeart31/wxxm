// P4 第三轮审测：知识库相关界面截图（只截现状，不修改任何代码）。
// 运行：node tools/audit/shot.js <baseUrl> <user> <pass> <outDir> <orderId>
const { chromium } = require('playwright-core');

const [,, base, user, pass, outDir, orderId] = process.argv;

(async () => {
  const browser = await chromium.launch({ channel: 'msedge', headless: true });
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 1000 } });
  const page = await ctx.newPage();
  const errors = [];
  page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', (e) => errors.push(String(e)));

  await page.goto(base + '/login', { waitUntil: 'networkidle' });
  await page.fill('#login-username', user);
  await page.fill('#login-password', pass);
  await page.click('button[type=submit]');
  await page.waitForTimeout(2500);

  await page.goto(base + '/knowledge', { waitUntil: 'networkidle' });
  await page.waitForTimeout(1500);
  await page.screenshot({ path: outDir + '/kb-list.png', fullPage: true });

  // 检索一次，截结果区
  const q = page.locator('#kb-q');
  if (await q.count()) {
    await q.fill('小米13 换屏加热温度和预热时间');
    await page.click('form.search__form button[type=submit]');
    await page.waitForTimeout(2500);
    await page.screenshot({ path: outDir + '/kb-search.png', fullPage: true });
    const hitCount = await page.locator('.hit').count();
    const noMatch = await page.locator('.empty-hint').count();
    console.log('search hits=' + hitCount + ' noMatchHint=' + noMatch);
  }

  // 域外问题
  if (await q.count()) {
    await q.fill('投影仪亮度不够怎么办');
    await page.click('form.search__form button[type=submit]');
    await page.waitForTimeout(2500);
    await page.screenshot({ path: outDir + '/kb-search-noanswer.png', fullPage: true });
    console.log('noanswer emptyHint=' + (await page.locator('.empty-hint').count()));
  }

  await page.goto(base + '/knowledge/1', { waitUntil: 'networkidle' });
  await page.waitForTimeout(1200);
  await page.screenshot({ path: outDir + '/kb-detail.png', fullPage: true });

  if (orderId) {
    await page.goto(base + '/orders/' + orderId, { waitUntil: 'networkidle' });
    await page.waitForTimeout(2500);
    await page.screenshot({ path: outDir + '/order-detail.png', fullPage: true });
    const panel = await page.locator('#kb-assistant-title').count();
    console.log('order panel=' + panel);
  }

  console.log('consoleErrors=' + errors.length);
  if (errors.length) console.log(errors.slice(0, 5).join('\n'));
  await browser.close();
})();
