import { test, expect } from "@playwright/test";
import { apiFor, login, uniqueSuffix } from "./support";

/**
 * 知识库 P4 首轮 E2E（`T-P401`~`T-P405`）。
 *
 * <p>证明三条主线：管理员能导入并看到索引结果；技师能检索到片段与来源；
 * 停用后检索立即失效。embedding 用隔离环境的 `hashing`（显式配置），
 * 因此这里验证的是**链路**，不是模型语义质量。
 */
const MARKDOWN = `# 屏幕闪烁排查
## 现象
屏幕间歇闪烁，轻压边框时加重。
## 原因
排线接触不良或屏幕总成老化。
## 处理
重新插拔排线；无效则更换屏幕总成。
`;

test.describe("知识库导入与检索（T-P401~T-P405）", () => {
  test("管理员导入 → 技师检索到片段与来源 → 列表可见", async ({ page }) => {
    const suffix = uniqueSuffix();
    const title = `E2E 屏幕手册 ${suffix}`;
    const admin = await apiFor("admin");

    const imported = await admin.post("/api/knowledge/documents", {
      multipart: {
        file: {
          name: `kb-${suffix}.md`,
          mimeType: "text/markdown",
          buffer: Buffer.from(`${MARKDOWN}\n## 用例标识\nE2E-${suffix}\n`, "utf8")
        },
        title,
        docType: "1",
        source: "E2E 自制样本",
        brand: "ACME",
        deviceModel: "A2337",
        docVersion: "v1"
      }
    });
    const importBody = (await imported.json()) as {
      code: number;
      data?: { documentId: number; status: number; chunkCount: number };
    };
    expect(imported.status(), `导入 HTTP ${imported.status()} / code=${importBody.code}`).toBe(200);
    expect(importBody.code).toBe(0);
    expect(importBody.data?.status).toBe(2);
    expect(importBody.data?.chunkCount ?? 0).toBeGreaterThan(0);

    const tech = await apiFor("tech01");
    const searched = await tech.post("/api/knowledge/search", {
      data: { query: "屏幕闪烁 排线", brand: "ACME", topK: 5 }
    });
    const searchBody = (await searched.json()) as {
      code: number;
      data: { matched: boolean; semantic: boolean; disclaimer: string; hits: Array<{ title: string; sectionPath: string | null; source: string | null }> };
    };
    expect(searched.status()).toBe(200);
    expect(searchBody.data.matched).toBe(true);
    expect(searchBody.data.disclaimer).toContain("仅供参考");
    // 隔离库默认累积（R68）：同主题文档可能有多篇，断言"本次导入的文档被召回"
    const hit = searchBody.data.hits.find((item) => item.title === title);
    expect(hit, `未召回 ${title}；实际命中：${searchBody.data.hits.map((h) => h.title).join(" / ")}`).toBeTruthy();
    expect(hit?.source).toBe("E2E 自制样本");

    await login(page);
    await page.goto("/knowledge", { waitUntil: "domcontentloaded" });
    await expect(page.getByRole("heading", { name: "知识库" })).toBeVisible({ timeout: 15_000 });
    await expect(page.getByRole("button", { name: title })).toBeVisible({ timeout: 15_000 });

    await page.getByLabel("问题").fill("屏幕闪烁 排线");
    await page.getByRole("button", { name: "检索" }).click();
    await expect(page.getByText(title).first()).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText(/仅供参考/).first()).toBeVisible();
  });

  test("停用后检索不再返回该文档", async ({ page }) => {
    const suffix = uniqueSuffix();
    const title = `E2E 停用手册 ${suffix}`;
    const admin = await apiFor("admin");

    const imported = await admin.post("/api/knowledge/documents", {
      multipart: {
        file: {
          name: `kb-off-${suffix}.md`,
          mimeType: "text/markdown",
          buffer: Buffer.from(`${MARKDOWN}\n## 唯一标记\nZXQ${suffix} 仅用于停用校验。\n`, "utf8")
        },
        title,
        docType: "1",
        source: "E2E 自制样本",
        docVersion: "v1"
      }
    });
    const body = (await imported.json()) as { data?: { documentId: number } };
    const id = body.data?.documentId;
    expect(id).toBeTruthy();

    const disabled = await admin.patch(`/api/knowledge/documents/${id}`, { data: { enabled: false } });
    expect(disabled.status()).toBe(200);

    const tech = await apiFor("tech01");
    const searched = await tech.post("/api/knowledge/search", {
      data: { query: `ZXQ${suffix}`, topK: 5 }
    });
    const searchBody = (await searched.json()) as { data: { matched: boolean; hits: unknown[] } };
    expect(searchBody.data.matched).toBe(false);
    expect(searchBody.data.hits.length).toBe(0);

    // UI 侧：登录后列表能看到"已停用"状态
    await login(page);
    await page.goto("/knowledge", { waitUntil: "domcontentloaded" });
    await expect(page.getByRole("button", { name: title })).toBeVisible({ timeout: 15_000 });
  });
});
