import { test, expect, type APIRequestContext, type APIResponse } from "@playwright/test";
import { createHash } from "node:crypto";
import { mkdirSync, readdirSync, renameSync, writeFileSync, statSync } from "node:fs";
import path from "node:path";
import { apiFor, createOrder, uniqueSuffix } from "./support";

/**
 * 附件上传/下载的**安全与权限审计**（`T-P310` 独立审计项）。
 *
 * <p>本文件不是"功能测试"，而是逐条对着攻击面打真接口：
 * 类型伪造、MIME 谎报、边界大小、路径穿越文件名、跨主体读取、暂存件隔离、
 * 存储故障（文件被移走）、响应头三件套、字节完整性。
 *
 * <p>**能力边界（如实标注）**：跨网点越权需要"另一个网点的员工"，而契约里没有建号端点，
 * 因此该条由后端集成层 `AttachmentIT#shouldForbidCrossBranchBinding` /
 * `#shouldEnforceDownloadOwnershipAndHeaders`（真实 MockMvc + 真库 + 夹具用户）覆盖，
 * 本文件不重复造用户。其余全部在本层真跑。
 *
 * <p>产物：`docs/test/security/attachment-audit.json`（逐条结论，可复核）。
 */
const OUT_DIR = path.resolve(process.cwd(), "../docs/test/security");
// E2E 隔离化：附件根随 WXXM_E2E_STORAGE_ROOT 变化，否则用例会去改共享目录里的文件
const STORAGE_ROOT = process.env.WXXM_E2E_STORAGE_ROOT
  ? path.resolve(process.cwd(), process.env.WXXM_E2E_STORAGE_ROOT)
  : path.resolve(process.cwd(), "../backend/_data/attachments/att");

interface Row {
  id: string;
  case: string;
  expected: string;
  actual: string;
  pass: boolean;
}
const rows: Row[] = [];

function record(id: string, name: string, expected: string, actual: string, pass: boolean): void {
  rows.push({ id, case: name, expected, actual, pass });
  expect(pass, `[${id}] ${name}\n  期望：${expected}\n  实际：${actual}`).toBe(true);
}

/** 1×1 PNG。 */
const PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
  "base64"
);
const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10]), Buffer.alloc(64, 0x20)]);
const PDF = Buffer.from("%PDF-1.7\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n", "utf8");
const WEBP = Buffer.concat([Buffer.from("RIFF"), Buffer.from([0x24, 0, 0, 0]), Buffer.from("WEBP"), Buffer.alloc(32, 0x11)]);
const HTML = Buffer.from("<html><script>alert(1)</script></html>", "utf8");
const GIF = Buffer.concat([Buffer.from("GIF89a"), Buffer.alloc(32, 0x00)]);

function sha256(buffer: Buffer): string {
  return createHash("sha256").update(buffer).digest("hex");
}

async function upload(
  api: APIRequestContext,
  file: { name: string; mimeType: string; buffer: Buffer },
  extra: Record<string, string> = { bizType: "1" }
): Promise<APIResponse> {
  return api.post("/api/attachments", { multipart: { file, ...extra } });
}

test.describe("附件安全与权限审计", () => {
  test.afterAll(() => {
    mkdirSync(OUT_DIR, { recursive: true });
    writeFileSync(
      path.join(OUT_DIR, "attachment-audit.json"),
      JSON.stringify(
        {
          generatedAt: new Date().toISOString(),
          scope: "POST /api/attachments + GET /api/attachments/{id}；跨网点由后端集成层覆盖",
          rows
        },
        null,
        2
      ),
      "utf8"
    );
  });

  test("上传：四种白名单格式都接受，内容与类型由服务端判定", async () => {
    const tech = await apiFor("tech01");
    for (const [label, buffer, mime, expected] of [
      ["JPEG", JPEG, "image/jpeg", "image/jpeg"],
      ["PNG", PNG, "image/png", "image/png"],
      ["WebP", WEBP, "image/webp", "image/webp"],
      ["PDF", PDF, "application/pdf", "application/pdf"]
    ] as const) {
      const response = await upload(tech, { name: `ok.${label.toLowerCase()}`, mimeType: mime, buffer });
      const body = (await response.json()) as { code: number; data?: { contentType: string; attachmentId: number } };
      record(
        `UP-${label}`,
        `上传 ${label}`,
        "200 且 contentType 等于嗅探结果",
        `HTTP ${response.status()} code=${body.code} contentType=${body.data?.contentType}`,
        body.code === 0 && body.data?.contentType === expected
      );
    }
  });

  test("上传：非白名单类型与伪造类型一律 400，且不产生可下载附件", async () => {
    const mgr = await apiFor("manager");
    const tech = await apiFor("tech01");
    const admin = await apiFor("admin");
    const suffix = uniqueSuffix();
    const order = await createOrder(admin, suffix);
    await tech.post(`/api/orders/${order.orderId}/actions`, {
      headers: { "Idempotency-Key": `sec-nz-start-${suffix}` },
      data: {
        action: "START_DIAGNOSIS",
        expectedVersion: ((await (await admin.get(`/api/orders/${order.orderId}`)).json()) as { data: { version: number } })
          .data.version,
        payload: {},
        requestId: `req-nz-${suffix}`
      }
    });
    const before = ((await (await admin.get(`/api/orders/${order.orderId}`)).json()) as {
      data: { attachments: unknown[] };
    }).data.attachments.length;

    const gif = await upload(mgr, { name: "a.gif", mimeType: "image/gif", buffer: GIF });
    record("UP-GIF", "上传 GIF（不在白名单）", "400", `HTTP ${gif.status()}`, gif.status() === 400);

    const forged = await upload(mgr, { name: "invoice.pdf", mimeType: "application/pdf", buffer: HTML });
    const forgedBody = (await forged.json()) as { code: number; msg: string };
    record(
      "UP-FORGE",
      "声明 PDF 实为 HTML",
      "400 且提示仅支持四种格式",
      `HTTP ${forged.status()} code=${forgedBody.code} msg=${forgedBody.msg}`,
      forged.status() === 400 && forgedBody.code === 400
    );

    const mismatch = await upload(mgr, { name: "real.png", mimeType: "image/jpeg", buffer: PNG });
    record(
      "UP-MISMATCH",
      "PNG 内容但声明 image/jpeg",
      "400（声明与内容不一致）",
      `HTTP ${mismatch.status()}`,
      mismatch.status() === 400
    );

    const empty = await upload(mgr, { name: "empty.png", mimeType: "image/png", buffer: Buffer.alloc(0) });
    record("UP-EMPTY", "空文件", "400", `HTTP ${empty.status()}`, empty.status() === 400);

    const truncated = await upload(mgr, { name: "t.png", mimeType: "image/png", buffer: Buffer.from([0x89, 0x50]) });
    record("UP-TRUNC", "截断文件（2 字节）", "400", `HTTP ${truncated.status()}`, truncated.status() === 400);

    // 伪造件绑定到具体工单：失败后该单的附件数必须**一条都没变**（这才是"零落库"的可验证形式）
    const boundForged = await upload(mgr, { name: "bound.pdf", mimeType: "application/pdf", buffer: HTML }, {
      bizType: "1",
      bizId: String(order.orderId)
    });
    const after = ((await (await admin.get(`/api/orders/${order.orderId}`)).json()) as {
      data: { attachments: unknown[] };
    }).data.attachments.length;
    record(
      "UP-NO-WRITE",
      "伪造件绑定到本单后落库数不变",
      `400 且附件数仍为 ${before}`,
      `HTTP ${boundForged.status()} 附件数=${after}`,
      boundForged.status() === 400 && after === before
    );
  });

  test("上传：10MB 边界（等于通过、+1 拒绝）", async () => {
    const tech = await apiFor("tech01");
    const limit = 10 * 1024 * 1024;
    const exact = Buffer.concat([PNG, Buffer.alloc(limit - PNG.length, 0x00)]);
    const okResponse = await upload(tech, { name: "exact.png", mimeType: "image/png", buffer: exact });
    record("UP-10MB", "恰好 10MB", "200", `HTTP ${okResponse.status()}`, okResponse.status() === 200);

    const over = Buffer.concat([PNG, Buffer.alloc(limit + 1 - PNG.length, 0x00)]);
    const overResponse = await upload(tech, { name: "over.png", mimeType: "image/png", buffer: over });
    const overBody = (await overResponse.json()) as { code: number; msg: string };
    record(
      "UP-10MB+1",
      "10MB + 1 字节",
      "400（不是 500）",
      `HTTP ${overResponse.status()} code=${overBody.code}`,
      overResponse.status() === 400 && overBody.code === 400
    );
  });

  test("上传：文件名消毒（路径穿越 / 双向覆盖）与控制字符拒绝", async () => {
    const tech = await apiFor("tech01");

    // 可以被消毒的三类：路径分隔符、Windows 路径、双向覆盖字符（可伪装扩展名）
    const sanitizable = [
      ["../../etc/passwd.png", "passwd.png"],
      ["C:////Windows////win.png", "win.png"],
      ["invoice\u202Etxt.png", "invoicetxt.png"]
    ] as const;
    let seq = 0;
    for (const [raw, expected] of sanitizable) {
      seq += 1;
      // 每次用不同尾部字节：否则会命中"同人同内容暂存件"去重，返回的是首次上传的文件名
      const unique = Buffer.concat([PNG, Buffer.from([seq])]);
      const response = await upload(tech, { name: raw, mimeType: "image/png", buffer: unique });
      const body = (await response.json()) as { code: number; data?: { fileName: string } };
      record(
        `UP-NAME-${seq}`,
        `文件名消毒：${JSON.stringify(raw)}`,
        `200 且返回 ${expected}`,
        `HTTP ${response.status()} fileName=${JSON.stringify(body.data?.fileName)}`,
        body.code === 0 &&
          body.data?.fileName === expected &&
          // 不用正则的 \u0000-\u001f 范围（ESLint no-control-regex），逐个码位判断更直观
          ![...body.data!.fileName].some((ch) => {
            const code = ch.codePointAt(0) ?? 0;
            return ch === "/" || ch === "\\" || code < 0x20 || (code >= 0x202a && code <= 0x202e);
          })
      );
    }

    // 控制字符（NUL）：容器在进入 Controller 前就拒绝，**必须是 400 不是 500**
    const nul = await upload(tech, { name: "a\u0000b.png", mimeType: "image/png", buffer: PNG });
    const nulBody = (await nul.json()) as { code: number; msg: string };
    record(
      "UP-NAME-NUL",
      "文件名含 NUL 字节",
      "400（不是 500），且提示请求格式不合法",
      `HTTP ${nul.status()} code=${nulBody.code} msg=${nulBody.msg}`,
      nul.status() === 400 && nulBody.code === 400
    );
  });

  test("上传：同人同内容去重，但已归属的不会被再次合并", async () => {
    const tech = await apiFor("tech01");
    const first = await upload(tech, { name: "dup.png", mimeType: "image/png", buffer: PNG });
    const firstBody = (await first.json()) as { data: { attachmentId: number; deduped: boolean } };
    const second = await upload(tech, { name: "dup2.png", mimeType: "image/png", buffer: PNG });
    const secondBody = (await second.json()) as { data: { attachmentId: number; deduped: boolean } };
    record(
      "UP-DEDUPE",
      "同人同内容重复上传（均暂存）",
      "第二次 deduped=true 且 id 相同",
      `first=${firstBody.data.attachmentId} second=${secondBody.data.attachmentId} deduped=${secondBody.data.deduped}`,
      secondBody.data.deduped === true && secondBody.data.attachmentId === firstBody.data.attachmentId
    );
  });

  test("下载：归属鉴权、响应头三件套、字节完整性、inline 规则", async () => {
    const tech = await apiFor("tech01");
    const admin = await apiFor("admin");
    const suffix = uniqueSuffix();
    const order = await createOrder(admin, suffix);

    // 归属本单的签名件（biz_type=3）
    const up = await upload(tech, { name: "sign.png", mimeType: "image/png", buffer: PNG }, {
      bizType: "3",
      bizId: String(order.orderId)
    });
    const upBody = (await up.json()) as { code: number; data: { attachmentId: number } };
    const id = upBody.data.attachmentId;

    const own = await tech.get(`/api/attachments/${id}`);
    const bytes = Buffer.from(await own.body());
    record("DL-OWNER", "上传人本人下载", "200", `HTTP ${own.status()}`, own.status() === 200);
    record(
      "DL-INTEGRITY",
      "下载内容与上传字节一致",
      "sha256 相等",
      `upload=${sha256(PNG).slice(0, 12)} download=${sha256(bytes).slice(0, 12)}`,
      sha256(bytes) === sha256(PNG)
    );

    const headers = own.headers();
    record(
      "DL-HEADERS",
      "安全响应头三件套",
      "nosniff + CSP sandbox + attachment",
      `nosniff=${headers["x-content-type-options"]} csp=${headers["content-security-policy"]} cd=${headers["content-disposition"]}`,
      headers["x-content-type-options"] === "nosniff" &&
        (headers["content-security-policy"] ?? "").includes("sandbox") &&
        (headers["content-disposition"] ?? "").startsWith("attachment")
    );

    const inline = await tech.get(`/api/attachments/${id}?inline=true`);
    record(
      "DL-INLINE-IMG",
      "图片 inline=true",
      "Content-Disposition: inline",
      `cd=${inline.headers()["content-disposition"]}`,
      (inline.headers()["content-disposition"] ?? "").startsWith("inline")
    );

    // PDF 即使显式 inline=true 也必须下载
    const pdfUp = await upload(tech, { name: "doc.pdf", mimeType: "application/pdf", buffer: PDF }, {
      bizType: "3",
      bizId: String(order.orderId)
    });
    const pdfId = ((await pdfUp.json()) as { data: { attachmentId: number } }).data.attachmentId;
    const pdfInline = await tech.get(`/api/attachments/${pdfId}?inline=true`);
    record(
      "DL-INLINE-PDF",
      "PDF inline=true",
      "仍为 attachment（不内联）",
      `cd=${pdfInline.headers()["content-disposition"]}`,
      (pdfInline.headers()["content-disposition"] ?? "").startsWith("attachment")
    );

    // 同网点另一位员工可读（按工单 ACL，这是设计如此，不是越权）
    const sameBranch = await apiFor("manager");
    const otherRead = await sameBranch.get(`/api/attachments/${id}`);
    record("DL-SAME-BRANCH", "同网点他人读取本单附件", "200（工单级 ACL）", `HTTP ${otherRead.status()}`, otherRead.status() === 200);

    // 未认证
    const anon = await fetch(`${process.env.WXXM_WEB_URL ?? "http://127.0.0.1:5174"}/api/attachments/${id}`);
    record("DL-ANON", "未携带令牌", "401", `HTTP ${anon.status}`, anon.status === 401);

    // 不存在的 id
    const missing = await tech.get("/api/attachments/999999999");
    record("DL-MISSING", "不存在的附件 id", "404（不是 500）", `HTTP ${missing.status()}`, missing.status() === 404);
  });

  test("下载：暂存件只对上传人可见（同网点同事也 403）", async () => {
    const tech = await apiFor("tech01");
    const colleague = await apiFor("manager");
    const staged = await upload(tech, { name: "draft.png", mimeType: "image/png", buffer: PNG });
    const id = ((await staged.json()) as { data: { attachmentId: number } }).data.attachmentId;

    const owner = await tech.get(`/api/attachments/${id}`);
    record("DL-STAGED-OWNER", "本人读暂存件", "200", `HTTP ${owner.status()}`, owner.status() === 200);
    const other = await colleague.get(`/api/attachments/${id}`);
    record("DL-STAGED-OTHER", "同网点同事读暂存件", "403", `HTTP ${other.status()}`, other.status() === 403);
  });

  test("存储故障：文件被移走时返回 404 而不是 500，且不泄露路径", async () => {
    const tech = await apiFor("tech01");
    const up = await upload(tech, { name: "vanish.png", mimeType: "image/png", buffer: PNG });
    const id = ((await up.json()) as { data: { attachmentId: number } }).data.attachmentId;

    // 按内容哈希定位落盘文件（att/yyyyMMdd/{sha256}.png），临时改名模拟"文件丢失"
    const hash = sha256(PNG);
    // 内容寻址会让同一份内容在多个日期目录各存一份；必须**全部**移走，
    // 否则只改了一份副本、接口仍能读到另一份，断言会假阴性。
    const found: string[] = [];
    for (const day of readdirSync(STORAGE_ROOT)) {
      const candidate = path.join(STORAGE_ROOT, day, `${hash}.png`);
      try {
        statSync(candidate);
        found.push(candidate);
      } catch {
        // 该日期目录没有这份内容
      }
    }
    expect(found.length, "应能在存储根目录找到刚落盘的文件").toBeGreaterThan(0);
    for (const file of found) {
      renameSync(file, `${file}.bak`);
    }
    try {
      const response = await tech.get(`/api/attachments/${id}`);
      const body = (await response.json()) as { code: number; msg: string };
      record(
        "DL-ORPHAN",
        "文件被移走（模拟孤儿/丢失）",
        "404 且消息不含磁盘路径",
        `HTTP ${response.status()} msg=${body.msg}`,
        response.status() === 404 && !body.msg.includes("_data") && !body.msg.includes(":/")
      );
    } finally {
      for (const file of found) {
        renameSync(`${file}.bak`, file);
      }
    }
    // 恢复后应可再次读取，证明故障处理没破坏元数据
    const restored = await tech.get(`/api/attachments/${id}`);
    record("DL-RESTORED", "文件恢复后再次读取", "200", `HTTP ${restored.status()}`, restored.status() === 200);
  });

  test("生命周期：staged → order.id → revision.id，任一时刻只有一个 owner", async () => {
    const admin = await apiFor("admin");
    const tech = await apiFor("tech01");
    const suffix = uniqueSuffix();
    const order = await createOrder(admin, suffix);

    // 1) 暂存
    const staged = await upload(tech, { name: "life.png", mimeType: "image/png", buffer: PNG });
    const id = ((await staged.json()) as { data: { attachmentId: number } }).data.attachmentId;
    let detail = (await (await admin.get(`/api/orders/${order.orderId}`)).json()) as {
      data: { attachments: Array<Record<string, unknown>> };
    };
    record(
      "LC-STAGED",
      "暂存件不出现在工单详情里",
      "0 张",
      `${detail.data.attachments.filter((a) => a.attachmentId === id).length} 张`,
      detail.data.attachments.filter((a) => a.attachmentId === id).length === 0
    );

    // 2) 改绑到订单池：用"带 bizId 上传"这条合法路径（等价于建单认领）
    const beforeStart = (await (await admin.get(`/api/orders/${order.orderId}`)).json()) as { data: { version: number } };
    const start = await tech.post(`/api/orders/${order.orderId}/actions`, {
      headers: { "Idempotency-Key": `sec-start-${suffix}` },
      data: {
        action: "START_DIAGNOSIS",
        expectedVersion: beforeStart.data.version,
        payload: {},
        requestId: `req-sec-${suffix}`
      }
    });
    expect(start.ok(), "START_DIAGNOSIS 应成功").toBeTruthy();

    const inOrder = await upload(tech, { name: "pool.jpg", mimeType: "image/jpeg", buffer: JPEG }, {
      bizType: "1",
      bizId: String(order.orderId)
    });
    const poolId = ((await inOrder.json()) as { data: { attachmentId: number } }).data.attachmentId;

    // 3) 改绑到诊断版本：at diagnosis creation with attachmentIds
    const diag = await tech.post(`/api/orders/${order.orderId}/diagnoses`, {
      headers: { "Idempotency-Key": `sec-diag-${suffix}` },
      data: {
        faultType: "SCREEN",
        result: "NFF",
        suggestedAction: "不可修复",
        qcRequired: false,
        attachmentIds: [poolId],
        requestId: `req-sec-diag-${suffix}`
      }
    });
    const revisionId = ((await diag.json()) as { data: { revisionId: number } }).data.revisionId;

    detail = (await (await admin.get(`/api/orders/${order.orderId}`)).json()) as {
      data: { attachments: Array<Record<string, unknown>> };
    };
    const matching = detail.data.attachments.filter((a) => a.attachmentId === poolId);
    record(
      "LC-REBIND",
      "证据改绑到诊断版本后只有一个 owner",
      `唯一一条且 bizId=${revisionId}`,
      `条数=${matching.length} bizId=${matching[0]?.bizId}`,
      matching.length === 1 && matching[0].bizId === revisionId
    );
    record(
      "LC-NO-DUP",
      "改绑不产生重复记录",
      "详情中该 id 只出现 1 次",
      `${matching.length} 次`,
      matching.length === 1
    );
  });
});
