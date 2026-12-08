import { expect, test } from "@playwright/test";
import { apiFor, createOrder, loginAs, uniqueSuffix } from "./support";

/**
 * 工单 → 智能维修助手（P5 一轮 / `ADR-0073`）。
 *
 * <p>隔离环境用 `FakeChatProvider`（WXXM_ASSISTANT_PROVIDER=fake，显式配置，不是默认值），
 * 因此本用例验证的是**业务链与界面状态**：结构化展示、引用卡（真实检索 chunk）、
 * 免责声明、生成追踪、追问保留历史——不是模型回答质量（真实模型由 live 测试与报告承担）。
 */
test.describe("工单智能维修助手", () => {
  test("技师在工单里生成结构化分析，引用可展开，追问保留历史", async ({ page }) => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    const manager = await apiFor("manager");

    // 导入与工单故障词有交集的通用手册（隔离环境 hashing 向量：正文必须含工单里的词元）
    const title = `E2E 助手手册 ${suffix}`;
    const imported = await manager.post("/api/knowledge/documents", {
      multipart: {
        file: {
          name: "e2e-assistant-manual.md",
          mimeType: "text/markdown",
          buffer: Buffer.from(
            `# ${title}\n\n适用于 E2E Model-${suffix}。\n\n## 屏幕闪烁排查\n屏幕闪烁或出现彩色竖线时，先断电重压排线座；仍异常则更换屏幕总成。\n\n## 拆装要点\n拆屏前必须断开电池。\n`
          )
        },
        title,
        docType: "1",
        source: "E2E 自制样本",
        docVersion: `v-${suffix}`
      }
    });
    expect(imported.ok(), `导入失败：${imported.status()} ${await imported.text()}`).toBeTruthy();
    const documentId = ((await imported.json()) as { data: { documentId: number } }).data.documentId;

    const order = await createOrder(admin, suffix);

    await loginAs(page, "tech01");
    await page.goto(`/orders/${order.orderId}`, { waitUntil: "domcontentloaded" });

    await page.getByRole("button", { name: "助手", exact: true }).click();
    const panel = page.getByRole("region", { name: "智能维修助手" });
    await expect(panel).toBeVisible();
    await expect(panel.getByRole("tab", { name: "智能分析" })).toHaveAttribute("aria-selected", "true");
    await expect(panel.getByText(/还没有生成过分析/)).toBeVisible();

    // 生成分析
    await panel.getByRole("button", { name: "发送", exact: true }).click();
    const answer = panel.locator(".answer").first();
    await expect(answer).toBeVisible({ timeout: 30_000 });

    // 回答类型与摘要（fake ok → ANSWERED）
    await expect(answer.getByText("已生成完整分析")).toBeVisible();
    await expect(answer.getByText(/排线接触不良/)).toBeVisible();

    // 结构化四节齐全
    await expect(answer.getByRole("heading", { name: "可能原因" })).toBeVisible();
    await expect(answer.getByRole("heading", { name: "检查步骤" })).toBeVisible();
    await expect(answer.getByRole("heading", { name: "维修建议" })).toBeVisible();
    await expect(answer.getByRole("heading", { name: "安全提示" })).toBeVisible();

    // 引用卡来自真实检索结果（导入的手册标题），不是模型编造
    await expect(answer.getByRole("heading", { name: /知识来源/ })).toBeVisible();
    const cite = answer.locator(".cite").first();
    // 标题会同时出现在 cite__title 与按钮可访问名里：显式限定到标题节点，避免 strict mode 歧义
    await expect(cite.locator(".cite__title")).toHaveText(title);

    // 展开引用原文 + 可跳转文档
    const citeHead = cite.getByRole("button").first();
    await expect(citeHead).toHaveAttribute("aria-expanded", "false");
    await citeHead.click();
    await expect(citeHead).toHaveAttribute("aria-expanded", "true");
    // 引用正文来自真实 chunk（具体是哪个章节取决于检索排序，断言"有原文且非空"而不是特定句子）
    const citeBody = cite.locator(".cite__content");
    await expect(citeBody).toBeVisible();
    expect((await citeBody.innerText()).trim().length).toBeGreaterThan(10);
    await expect(cite.getByRole("link", { name: "查看文档与章节" })).toBeVisible();

    // 免责声明与审阅标记（后端权威下发）
    await expect(answer.getByText(/不构成保修判定/)).toBeVisible();
    await expect(answer.getByText(/需技师审阅确认/)).toBeVisible();

    // 追问：同一面板继续提问，历史保留两条
    await panel.locator("#assist-question").fill("更换屏幕后需要做哪些检查");
    await panel.getByRole("button", { name: "发送", exact: true }).click();
    await expect(panel.locator(".answer")).toHaveCount(2, { timeout: 30_000 });
    // 最新一条在最前
    await expect(panel.locator(".answer").first().getByText(/更换屏幕后需要做哪些检查/)).toBeVisible();

    // 生成过程不阻塞页面：其他分区仍可用
    await page.getByRole("tab", { name: "概览" }).click();
    await expect(page.getByRole("region", { name: "工单进度" })).toBeVisible();
    await expect(panel.locator(".answer")).toHaveCount(2);

    // 清理：停用本用例导入的文档（保留行供审计，但不再参与检索，避免累积挤占其他用例的 Top-K）
    const disabled = await manager.patch(`/api/knowledge/documents/${documentId}`, { data: { enabled: false } });
    expect(disabled.ok(), `停用失败：${disabled.status()} ${await disabled.text()}`).toBeTruthy();
  });

  test("无相关资料：第一层拒答不伪装成失败，也不编造依据", async ({ page }) => {
    const suffix = uniqueSuffix();
    const admin = await apiFor("admin");
    // 不导入任何知识：库内没有与问题相关的手册
    const order = await createOrder(admin, suffix);

    await loginAs(page, "tech01");
    await page.goto(`/orders/${order.orderId}`, { waitUntil: "domcontentloaded" });
    await page.getByRole("button", { name: "助手", exact: true }).click();
    const panel = page.getByRole("region", { name: "智能维修助手" });

    await panel.locator("#assist-question").fill(`完全无关的问题 xyzzyq-${suffix}`);
    await panel.getByRole("button", { name: "发送", exact: true }).click();

    const answer = panel.locator(".answer").first();
    await expect(answer).toBeVisible({ timeout: 30_000 });
    // 回答类型是"知识库无相关资料"，不是"生成失败"（两者语义不同）
    await expect(answer.getByText("知识库无相关资料")).toBeVisible();
    await expect(answer.getByRole("heading", { name: "建议人工检查" })).toBeVisible();
    await expect(answer.getByText(/没有检索到与该问题相关的资料/)).toBeVisible();
    // 没有任何引用卡（不能编造来源）
    await expect(answer.locator(".cite")).toHaveCount(0);
  });
});
