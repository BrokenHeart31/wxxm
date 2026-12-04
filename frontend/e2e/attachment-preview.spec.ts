import AxeBuilder from "@axe-core/playwright";
import { expect, test } from "@playwright/test";
import { apiFor, createOrder, loginAs, uniqueSuffix } from "./support";

const photo = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aX2QAAAAASUVORK5CYII=",
  "base64"
);

for (const width of [1440, 390]) {
  test(`工单证据图片预览与原件下载（${width}px）`, async ({ page }, testInfo) => {
    await page.setViewportSize({ width, height: width === 390 ? 844 : 900 });
    const admin = await apiFor("admin");
    const intake = await apiFor("cs01");
    try {
      const { orderId } = await createOrder(intake, uniqueSuffix());
      const fileName = "屏幕故障证据.png";
      const uploaded = await admin.post("/api/attachments", {
        multipart: {
          file: { name: fileName, mimeType: "image/png", buffer: photo },
          bizType: "1",
          bizId: String(orderId)
        }
      });
      expect(uploaded.ok()).toBeTruthy();
      const { code, data } = await uploaded.json();
      expect(code).toBe(0);
      const endpoint = `/api/attachments/${data.attachmentId}`;

      await loginAs(page, "admin");
      await page.goto(`/orders/${orderId}`);
      await page.getByRole("tab", { name: "附件", exact: true }).click();
      const row = page.getByRole("listitem").filter({ hasText: fileName });
      const preview = row.getByRole("button", { name: /^预览/ });
      await preview.focus();
      const response = page.waitForResponse((item) => new URL(item.url()).pathname === endpoint);
      await page.keyboard.press("Enter");
      const inline = await response;
      expect(inline.status()).toBe(200);
      expect(inline.headers()["content-disposition"]).toMatch(/^inline;/);
      const dialog = page.getByRole("dialog", { name: fileName });
      const image = dialog.getByRole("img");
      await expect.poll(() => image.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
      await page.screenshot({ path: testInfo.outputPath(`preview-${width}.png`) });

      const accessibility = await new AxeBuilder({ page }).include('[role="dialog"]').withTags([
        "wcag2a", "wcag2aa", "wcag21a", "wcag21aa"
      ]).analyze();
      await testInfo.attach("axe", {
        body: JSON.stringify({
          violations: accessibility.violations.map(({ id, impact }) => ({ id, impact })),
          incomplete: accessibility.incomplete.map(({ id, nodes }) => ({ id, targets: nodes.map(({ target }) => target) })),
          passed: accessibility.passes.map(({ id }) => id)
        }, null, 2),
        contentType: "application/json"
      });
      expect(accessibility.passes.length).toBeGreaterThan(0);
      expect(accessibility.violations).toEqual([]);

      const close = dialog.getByRole("button", { name: "关闭", exact: true });
      await expect(close).toBeFocused();
      await page.keyboard.press("Shift+Tab");
      await expect(dialog.getByRole("button", { name: "下载原件", exact: true })).toBeFocused();
      await page.keyboard.press("Tab");
      await expect(close).toBeFocused();
      const downloaded = page.waitForEvent("download");
      await dialog.getByRole("button", { name: "下载原件", exact: true }).click();
      expect((await downloaded).suggestedFilename()).toBe(fileName);
      await page.keyboard.press("Escape");
      await expect(preview).toBeFocused();

      const corrupt = `${endpoint}?inline=true`;
      await page.route(corrupt, (route) => route.fulfill({ contentType: "image/png", body: "corrupt" }));
      await preview.click();
      await expect(dialog.getByRole("alert")).toContainText("无法显示这张图片");
      await page.keyboard.press("Escape");
      await page.unroute(corrupt);
      await preview.click();
      await expect.poll(() => image.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);

      await page.keyboard.press("Escape");
      let release = (): void => {};
      const delayed = new Promise<void>((resolve) => { release = resolve; });
      await page.route(corrupt, async (route) => {
        await delayed;
        await route.fulfill({ status: 404, json: { code: 404, msg: "旧请求失败" } });
      }, { times: 1 });
      try {
        const requested = page.waitForRequest((item) => new URL(item.url()).pathname === endpoint);
        await preview.click();
        await requested;
        await expect(dialog.getByRole("status")).toContainText("正在加载图片");
        await page.keyboard.press("Escape");
        await expect(preview).toBeFocused();
        await preview.click();
        await expect.poll(() => image.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
        const stale = page.waitForResponse((item) => item.status() === 404 && new URL(item.url()).pathname === endpoint);
        release();
        await (await stale).finished();
        await expect(image).toBeVisible();
        await expect(dialog.getByRole("alert")).toHaveCount(0);
      } finally {
        release();
      }
    } finally {
      await admin.dispose();
      await intake.dispose();
    }
  });
}
