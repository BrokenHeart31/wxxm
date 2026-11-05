import { test, expect } from "@playwright/test";
import { createHash } from "node:crypto";
import { existsSync } from "node:fs";
import path from "node:path";
import { apiFor, uniqueSuffix } from "./support";

/**
 * 附件安全扫描的业务闭环（`T-P316`）。
 *
 * <p>**这条用例证明什么、不证明什么**：
 * 它证明"扫描结论能改变业务结果"——恶意文件在真实 HTTP 层被拒（422/4501）、
 * 正式存储目录不出现该对象；干净文件正常入库、落盘键等于内容哈希。
 * 它**不证明**"能检出真实病毒"：隔离 E2E 环境没有 clamd，后端以
 * `WXXM_ATTACHMENT_SCAN_PROVIDER=fake`（echo 模式）启动，只对 EICAR 串做确定性判定。
 * 真实引擎的验证见 `ClamAvScanProviderTest`（真实 socket 协议）与 `ClamAVLiveIT`。
 *
 * <p>EICAR 串藏在 PDF 注释里，是为了先通过"魔数白名单"再进入扫描——
 * 纯文本的 EICAR 文件会在类型校验阶段就被 400 拒掉，测不到扫描分支。
 */
const STORAGE_ROOT = process.env.WXXM_E2E_STORAGE_ROOT
  ? path.resolve(process.cwd(), process.env.WXXM_E2E_STORAGE_ROOT)
  : path.resolve(process.cwd(), "../backend/_data/attachments/att");

// 每轮注入唯一标记：E2E 库与附件目录按 `ADR-0068` 默认累积，若沿用固定内容，
// 下一轮会命中"暂存去重"而**不再写盘**，此时按当天日期目录断言 `existsSync` 会假失败。
// 唯一内容让每条用例真正验证"本次上传的落盘键 = 内容哈希"，跨天/跨轮可复现。
const RUN_TAG = uniqueSuffix();

const CLEAN_PDF = Buffer.from(
  `%PDF-1.7\n% e2e-run-${RUN_TAG}\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n`,
  "utf8"
);

const EICAR_PDF = Buffer.from(
  `%PDF-1.7\n% e2e-run-${RUN_TAG}\n` +
    "% X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*\n" +
    "1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n",
  "utf8"
);

function sha256(buffer: Buffer): string {
  return createHash("sha256").update(buffer).digest("hex");
}

/** 与后端 `LocalDate.now()` 同口径（东八区）。 */
function dayKey(): string {
  const now = new Date(Date.now() + 8 * 3600 * 1000);
  return now.toISOString().slice(0, 10).replace(/-/g, "");
}

function storedPath(buffer: Buffer, extension: string): string {
  return path.join(STORAGE_ROOT, dayKey(), sha256(buffer) + extension);
}

test.describe("附件安全扫描（T-P316）", () => {
  test("恶意 PDF（EICAR）：422 + 4501，正式存储无对象", async () => {
    const tech = await apiFor("tech01");

    const response = await tech.post("/api/attachments", {
      multipart: {
        file: { name: "eicar.pdf", mimeType: "application/pdf", buffer: EICAR_PDF },
        bizType: "1"
      }
    });
    const body = (await response.json()) as {
      code: number;
      msg: string;
      data?: { reason?: string; scanStatus?: string; retryable?: boolean };
    };

    expect(response.status(), `实际 HTTP ${response.status()} / code=${body.code}`).toBe(422);
    expect(body.code).toBe(4501);
    expect(body.data?.reason).toBe("ATTACHMENT_INFECTED");
    expect(body.data?.retryable).toBe(false);
    // 响应不得泄露签名名 / 引擎细节
    expect(JSON.stringify(body)).not.toContain("EICAR");
    // 关键断言：拒收的文件没有进入正式存储
    expect(existsSync(storedPath(EICAR_PDF, ".pdf"))).toBe(false);
  });

  test("干净 PDF：扫描通过后入库，落盘键等于内容哈希", async () => {
    const tech = await apiFor("tech01");

    const response = await tech.post("/api/attachments", {
      multipart: {
        file: { name: "clean.pdf", mimeType: "application/pdf", buffer: CLEAN_PDF },
        bizType: "1"
      }
    });
    const body = (await response.json()) as { code: number; data?: { attachmentId: number; sha256: string } };

    expect(response.status(), `实际 HTTP ${response.status()} / code=${body.code}`).toBe(200);
    expect(body.code).toBe(0);
    expect(body.data?.sha256).toBe(sha256(CLEAN_PDF));
    expect(existsSync(storedPath(CLEAN_PDF, ".pdf"))).toBe(true);
  });
});
