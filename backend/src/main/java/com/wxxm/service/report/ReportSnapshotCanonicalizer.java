package com.wxxm.service.report;

import com.wxxm.common.JsonCanonicalizer;
import com.wxxm.common.JsonSupport;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

/**
 * 报告快照的规范化与 `content_hash`（`docs/api/api-spec.md §1.7` 的 7 条、`09 §1.7`、`ADR-0042`）。
 *
 * <p>**7 条规范化口径（写死，实现与验证都必须照此）**：
 * <ol>
 *   <li>object 的 key 按 UTF-8 字节序升序；无缩进；`,` 与 `:` 后不带空格；</li>
 *   <li>金额：一律字符串 + 固定 2 位小数（`"1280.00"`），禁科学计数法；</li>
 *   <li>时间：`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`（含毫秒与偏移）；</li>
 *   <li>空值省略 key（不写 `"x":null`）；</li>
 *   <li>数组保持业务顺序、不排序；</li>
 *   <li>布尔小写 `true`/`false`；</li>
 *   <li>字符串做 Unicode NFC 归一化，不做大小写折叠。</li>
 * </ol>
 *
 * <p>第 1、4、5、6、7 条由 {@link JsonCanonicalizer} 承担；第 2、3 条由**快照构造方**
 * （{@link ReportSnapshotBuilder}）保证——规范化器不猜语义。这正是不把 7 条全部塞进
 * 规范化器的原因：它同时服务 `idempotency_record.request_hash`，那里金额可能出现在任意位置。
 *
 * <p>**可复算性**：`content_hash = SHA-256(规范化 JSON)`，因此落库的 `snapshot_json` 可以
 * "再规范化一次再算哈希"来校验是否被篡改（`GET /reports/{id}` / `issue` 的 `4102` 判据）。
 * 这一点很关键：MySQL 的 `JSON` 列会重排 key，直接对读回的文本算哈希会必然不一致。
 */
public final class ReportSnapshotCanonicalizer {

    private ReportSnapshotCanonicalizer() {
    }

    /**
     * 快照产物。
     *
     * @param json 规范化后的 JSON（直接落 `report_version.snapshot_json`）
     * @param hash 小写 hex SHA-256（64 位，落 `report_version.content_hash`）
     */
    public record Snapshot(String json, String hash) {
    }

    /**
     * 由字段表生成快照（字段插入顺序无关——规范化器会按 UTF-8 字节序重排 key）。
     *
     * @param fields 快照字段（必须**恰好**是 `endpoints-qc-report.md §2` 列出的全集）
     * @return 规范化 JSON + 哈希
     */
    public static Snapshot of(Map<String, Object> fields) {
        String canonical = JsonCanonicalizer.canonicalize(JsonSupport.toJson(fields));
        return new Snapshot(canonical, sha256Hex(canonical));
    }

    /**
     * 由已存在的 `snapshot_json` 复算哈希（防篡改校验的唯一口径）。
     *
     * @param snapshotJson 库里的 `snapshot_json`（可能是 MySQL 重排过 key 的文本）
     * @return 小写 hex SHA-256
     */
    public static String hashOf(String snapshotJson) {
        return sha256Hex(JsonCanonicalizer.canonicalize(snapshotJson));
    }

    /**
     * SHA-256 小写 hex（UTF-8 字节）。
     *
     * @param input 输入
     * @return 64 位小写 hex
     */
    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}
