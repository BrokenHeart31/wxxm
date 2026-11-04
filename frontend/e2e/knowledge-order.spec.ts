import { expect, test } from "@playwright/test";
import { apiFor, createOrder, loginAs, uniqueSuffix } from "./support";

/**
 * 工单详情 → 维修资料（`T-P403` 二轮）。
 *
 * <p>验证的是**技师在真实工单里能不能拿到资料**，而不是"知识库页面能打开"：
 * 建单 → 打开工单 → 进"维修资料"分区 → 看到与设备/故障相关的片段与出处。
 *
 * <p>隔离环境用 `hashing`（非语义）向量，因此断言里要求 UI 明确标注"非语义"，
 * 不允许把词法基线说成语义检索。
 */
test.describe("工单维修资料", () => {
  test("技师在工单里检索到资料并看到来源与免责声明", async ({ page }) => {
    const suffix = uniqueSuffix();
    // 建单要 order:create（TECH 没有），改用 admin；导入要 kb:manage（manager）；UI 用技师
    const admin = await apiFor("admin");
    const manager = await apiFor("manager");

    // 通用 SOP（brand/model 为空 → 对所有机型可见），内容与工单故障描述有交集
    const title = `E2E 维修资料 ${suffix}`;
    const imported = await manager.post("/api/knowledge/documents", {
      multipart: {
        file: {
          name: "e2e-order-manual.md",
          mimeType: "text/markdown",
          // 把机型写进正文：工单上下文查询里含品牌/型号词元，若正文完全没有它们，
          // 隔离环境（hashing 词法向量）的 IDF 覆盖率会被这些未命中的词元拉低到门限以下。
          buffer: Buffer.from(
            `# ${title}\n\n适用于 E2E Model-${suffix}。\n\n## 屏幕闪烁排查\n屏幕出现闪烁或彩色竖线时，先断电重压排线座；仍异常则更换屏幕总成。\n`
          )
        },
        title,
        docType: "1",
        source: "E2E 自制样本",
        docVersion: `v-${suffix}`
      }
    });
    expect(imported.ok(), `导入失败：${imported.status()} ${await imported.text()}`).toBeTruthy();

    const order = await createOrder(admin, suffix);

    await loginAs(page, "tech01");
    await page.goto(`/orders/${order.orderId}`, { waitUntil: "domcontentloaded" });

    const tab = page.getByRole("tab", { name: "智能助手" });
    await expect(tab).toBeVisible();
    await tab.click();
    // P5 起「维修资料」并入「智能助手」的子页（智能分析 / 资料检索），检索能力原样保留
    await page.getByRole("tab", { name: "资料检索" }).click();

    const panel = page.getByRole("region", { name: "维修资料检索" });
    await expect(panel).toBeVisible();

    // 上下文来自工单（品牌 + 型号），不是手填
    // 型号在上下文 chip 与命中正文里都会出现，取第一个即可（strict mode 要求唯一）
    await expect(panel.getByText(`E2E Model-${suffix}`).first()).toBeVisible();

    // 结果卡片带文档标题与来源
    const hit = panel.locator(".hit").filter({ hasText: title }).first();
    await expect(hit).toBeVisible();
    await expect(hit.getByText(/相关度 \d+%/)).toBeVisible();
    await expect(hit.getByText(/来源：E2E 自制样本/)).toBeVisible();

    // 必须明确"这是资料，不是 AI 结论"
    await expect(panel.getByText(/不是诊断结论/)).toBeVisible();
    await expect(panel.getByText(/仅供参考/)).toBeVisible();

    // 隔离环境用词法向量：必须如实标注非语义
    await expect(panel.getByText(/离线词法向量/)).toBeVisible();

    // 展开原文
    await hit.getByRole("button", { name: "展开原文" }).click();
    await expect(hit.getByRole("button", { name: "收起原文" })).toBeVisible();

    // 不影响既有分区
    await page.getByRole("tab", { name: "概览" }).click();
    await expect(page.getByRole("region", { name: "工单进度" })).toBeVisible();
  });
});
