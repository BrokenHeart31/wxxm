import { test, expect, type Page } from "@playwright/test";
import { advanceToQuoting, advanceToRepairing, apiContext, createAndSendQuote, createOrder, login, uniqueSuffix } from "./support";

/**
 * 键盘与焦点走查（`T-P303` 第四项）。
 *
 * <p>**为什么必须单独立这一组**：axe 只看静态语义，**看不到**"Tab 能不能到""焦点会不会跑进后台""Esc 关完焦点去哪了"。
 * 而这三点正是键盘用户能不能用这套系统干活的分界线。
 *
 * <p>断言策略：用 `document.activeElement` 的真实归属做判据（不是看有没有 `outline` 样式，
 * 那只能证明"画了框"，不能证明"焦点在正确的位置"）。
 */

/** 焦点是否落在某个对话框内。 */
async function focusInsideDialog(page: Page): Promise<boolean> {
  return page.evaluate(() => {
    const active = document.activeElement;
    if (!active) {
      return false;
    }
    return active.closest('[role="dialog"]') !== null;
  });
}

/** 当前焦点元素的可读描述（用于失败时定位）。 */
async function activeDescription(page: Page): Promise<string> {
  return page.evaluate(() => {
    const active = document.activeElement as HTMLElement | null;
    if (!active) {
      return "(none)";
    }
    return `${active.tagName.toLowerCase()}${active.getAttribute("aria-label") ? `[${active.getAttribute("aria-label")}]` : ""}:${(active.textContent ?? "").trim().slice(0, 24)}`;
  });
}

/** 打开已满足完成维修前置条件的 S40 工单。 */
async function openWorkingOrder(page: Page): Promise<void> {
  const api = await apiContext(page);
  const suffix = uniqueSuffix();
  const order = await createOrder(api, suffix);
  await advanceToRepairing(api, order, suffix);
  await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
}

test.describe("键盘与焦点", () => {
  test("动作抽屉：焦点进入 → Tab 不逃逸 → Esc 关闭并归还焦点", async ({ page }) => {
    await login(page);
    await openWorkingOrder(page);

    const trigger = page.getByRole("button", { name: "完成维修", exact: true });
    await expect(trigger).toBeVisible();
    const triggerText = ((await trigger.textContent()) ?? "").trim();
    await trigger.click();

    const dialog = page.getByRole("dialog");
    await expect(dialog).toBeVisible();
    await expect.poll(() => focusInsideDialog(page), { message: "打开后焦点应进入对话框" }).toBe(true);

    // Tab 15 次：焦点必须始终留在对话框内（不能跑到背景内容）
    for (let step = 0; step < 15; step += 1) {
      await page.keyboard.press("Tab");
      expect(
        await focusInsideDialog(page),
        `第 ${step + 1} 次 Tab 后焦点逃出对话框，当前焦点：${await activeDescription(page)}`
      ).toBe(true);
    }

    await page.keyboard.press("Escape");
    await expect(dialog).toBeHidden();
    // 关闭后焦点回到触发按钮（键盘用户不该被丢回页面顶部）
    await expect
      .poll(async () => ((await page.evaluate(() => document.activeElement?.textContent ?? "")) as string).includes(triggerText), {
        message: `关闭后焦点应回到「${triggerText}」`
      })
      .toBe(true);
  });

  test("确认弹窗：焦点进入弹窗且 Tab 不逃逸到背景", async ({ page }) => {
    await login(page);
    const api = await apiContext(page);
    const suffix = uniqueSuffix();
    const order = await createOrder(api, suffix);
    await advanceToQuoting(api, order, suffix);
    await createAndSendQuote(api, order, suffix);
    await page.goto(`/orders/${order.orderId}`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    const confirmTrigger = page.getByRole("button", { name: "记录客户确认" });
    await confirmTrigger.click();

    const dialog = page.getByRole("dialog");
    await expect(dialog).toBeVisible();
    await expect.poll(() => focusInsideDialog(page)).toBe(true);
    for (let step = 0; step < 8; step += 1) {
      await page.keyboard.press("Tab");
      expect(await focusInsideDialog(page), `第 ${step + 1} 次 Tab 逃出弹窗：${await activeDescription(page)}`).toBe(true);
    }
    await page.keyboard.press("Escape");
    await expect(dialog).toBeHidden();
  });

  test("全局导航：Tab 可达，且焦点元素都有可访问名", async ({ page }) => {
    await login(page);
    const seen: string[] = [];
    for (let step = 0; step < 12; step += 1) {
      await page.keyboard.press("Tab");
      const info = await page.evaluate(() => {
        const active = document.activeElement as HTMLElement | null;
        if (!active) {
          return null;
        }
        const name =
          active.getAttribute("aria-label") ??
          (active.textContent ?? "").trim() ??
          "";
        return { tag: active.tagName.toLowerCase(), name: name.trim(), visible: active.offsetParent !== null };
      });
      if (!info) {
        continue;
      }
      expect(info.visible, `第 ${step + 1} 次 Tab 落在了不可见元素上`).toBe(true);
      expect(["a", "button", "input", "select", "textarea", "div"].includes(info.tag)).toBe(true);
      expect(info.name.length, `第 ${step + 1} 次 Tab 的焦点元素没有可访问名（${info.tag}）`).toBeGreaterThan(0);
      seen.push(`${info.tag}:${info.name.slice(0, 16)}`);
    }
    expect(seen.length).toBeGreaterThan(5);
  });

  test("路由切换更新 document.title", async ({ page }) => {
    await login(page);
    const homeTitle = await page.title();
    await page.goto("/orders", { waitUntil: "networkidle" });
    const listTitle = await page.title();
    expect(listTitle).not.toBe(homeTitle);
    expect(listTitle.length).toBeGreaterThan(0);
  });

  test("状态徽标带文字，不只靠颜色", async ({ page }) => {
    await login(page);
    await page.goto("/orders", { waitUntil: "networkidle" });
    const badge = page.locator(".badge").first();
    await expect(badge).toBeVisible();
    const text = ((await badge.textContent()) ?? "").trim();
    expect(text.length, "状态徽标必须有文字标签").toBeGreaterThan(0);
  });

  test("宽表格在窄屏下可聚焦并可键盘滚动", async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await login(page);
    await page.goto("/orders", { waitUntil: "networkidle" });
    const scroller = page.locator(".table-scroll").first();
    await expect(scroller).toBeVisible();
    const info = await scroller.evaluate((element) => ({
      tabIndex: (element as HTMLElement).tabIndex,
      overflow: element.scrollWidth > element.clientWidth + 1,
      role: element.getAttribute("role"),
      label: element.getAttribute("aria-label")
    }));
    expect(info.tabIndex, "横向滚动的表格容器必须可聚焦（WCAG 2.1.1）").toBeGreaterThanOrEqual(0);
    expect(info.role).toBe("region");
    expect((info.label ?? "").length).toBeGreaterThan(0);

    await scroller.focus();
    expect(await page.evaluate(() => document.activeElement?.classList.contains("table-scroll"))).toBe(true);
    if (info.overflow) {
      // 键盘右移应真的产生滚动（否则"可聚焦"只是摆设）
      const before = await scroller.evaluate((element) => element.scrollLeft);
      await page.keyboard.press("ArrowRight");
      await page.keyboard.press("ArrowRight");
      await expect
        .poll(() => scroller.evaluate((element) => element.scrollLeft), { message: "方向键应能滚动表格" })
        .toBeGreaterThan(before);
    }
  });

  test("报价草稿表单：每个输入都有可访问名", async ({ page }) => {
    await login(page);
    await page.goto("/orders/8200003", { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: "报价与配件", exact: true }).click();
    const openButton = page.getByRole("button", { name: /新建报价|修改草稿|重新报价/ }).first();
    await openButton.click();
    await expect(page.locator(".draft-form")).toBeVisible();

    const inputs = page.locator(".draft-form input");
    const count = await inputs.count();
    expect(count).toBeGreaterThan(0);
    for (let index = 0; index < count; index += 1) {
      const input = inputs.nth(index);
      const accessibleName = await input.evaluate((element) => {
        const id = element.getAttribute("id");
        const label = id ? document.querySelector(`label[for="${id}"]`) : null;
        return (label?.textContent ?? element.getAttribute("aria-label") ?? "").trim();
      });
      expect(accessibleName.length, `第 ${index + 1} 个输入缺少可访问名`).toBeGreaterThan(0);
    }
  });

  test("工单分区标签：方向键切换、漫游 tabindex、面板与标签互相关联（T-P312）", async ({ page }) => {
    await login(page);
    await page.goto("/orders?status=40", { waitUntil: "networkidle" });
    const link = page.locator(".order-link").first();
    await expect(link).toHaveAttribute("href", /\/orders\/\d+/);
    await page.goto((await link.getAttribute("href"))!, { waitUntil: "networkidle" });

    const overview = page.getByRole("tab", { name: "概览", exact: true });
    await overview.focus();
    // 漫游 tabindex：当前标签是 0，其余是 -1（Tab 键不会逐个停留）
    await expect(overview).toHaveAttribute("tabindex", "0");
    const work = page.getByRole("tab", { name: "诊断与维修", exact: true });
    await expect(work).toHaveAttribute("tabindex", "-1");

    // 右箭头切到下一个标签，焦点跟随
    await page.keyboard.press("ArrowRight");
    await expect(work).toHaveAttribute("aria-selected", "true");
    await expect(work).toHaveAttribute("tabindex", "0");
    await expect(overview).toHaveAttribute("tabindex", "-1");
    await expect(work).toBeFocused();

    // 面板与标签通过 aria-controls / aria-labelledby 双向关联
    await expect(work).toHaveAttribute("aria-controls", "panel-work");
    await expect(page.getByRole("tabpanel", { name: "诊断与维修" })).toHaveAttribute("aria-labelledby", "tab-work");
    await page.keyboard.press("ArrowLeft");
    await expect(overview).toBeFocused();

    // End 跳到最后一个标签，Home 回到第一个
    await page.keyboard.press("End");
    const attachments = page.getByRole("tab", { name: "附件", exact: true });
    await expect(attachments).toHaveAttribute("aria-selected", "true");
    await expect(attachments).toBeFocused();
    await page.keyboard.press("Home");
    await expect(overview).toHaveAttribute("aria-selected", "true");
    await expect(overview).toBeFocused();
  });

  test("收起侧栏后导航链接仍有可访问名（T-P312）", async ({ page }) => {
    await login(page);
    await page.getByRole("button", { name: "收起导航" }).click();

    // 文字标签被 display:none 后，链接的可访问名必须由 aria-label 提供，
    // 否则读屏只能念出"链接"两个字（这是修复前的真实缺陷）。
    const links = page.locator("nav[aria-label='主导航'] a.nav__link");
    const count = await links.count();
    expect(count).toBeGreaterThan(0);
    for (let index = 0; index < count; index += 1) {
      const name = (await links.nth(index).getAttribute("aria-label"))?.trim();
      expect(name && name.length > 0, `第 ${index + 1} 个导航链接在收起态缺少可访问名`).toBeTruthy();
    }

    // 展开后恢复可见文字，同时不应残留 aria-label 覆盖（避免与可见文字不一致）
    await page.getByRole("button", { name: "展开导航" }).click();
    await expect(links.first()).not.toHaveAttribute("aria-label", /.+/);
  });
});
