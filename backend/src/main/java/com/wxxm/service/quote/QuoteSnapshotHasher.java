package com.wxxm.service.quote;

import com.wxxm.common.JsonCanonicalizer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

/**
 * 报价快照与哈希（`endpoints-quote-part.md §1` 的 `snapshot_json` / `snapshot_hash` 口径、
 * `api-spec §5.3` / `09 §1.7` 的 7 条规范化）。
 *
 * <p>**关键可复算性约束**：`snapshot_hash = SHA-256(规范化 JSON)`，且落库的 `snapshot_json` 就是
 * **同一份规范化 JSON**。因此 `CONFIRM_QUOTE` 时可以"把库里的 `snapshot_json` 再规范化一次再算哈希"
 * 来校验是否被篡改——这也是 `shouldRejectConfirmWhenSnapshotHashMismatch`（`4105`）的实现基础。
 *
 * <p>为了让 MySQL 的 JSON 往返**不改变值**：
 * <ul>
 *   <li>金额一律**字符串 + 2 位小数**（`"1280.00"`），`taxRate` 4 位、`discountPct` 2 位；</li>
 *   <li>计数类（`lineNo`/`versionNo`/`itemType`/`warrantyStatus`）用整数——整数在 JSON 文本里往返稳定；</li>
 *   <li>**禁止**把浮点数写进快照（`0.1` 往返可能变 `0.1` 也可能变 `0.10000000000000001`）。</li>
 * </ul>
 */
public final class QuoteSnapshotHasher {

    private QuoteSnapshotHasher() {
    }

    /**
     * 快照产物。
     *
     * @param json 规范化后的 JSON（直接落 `quote_version.snapshot_json`）
     * @param hash 小写 hex SHA-256（64 位，落 `snapshot_hash`）
     */
    public record Snapshot(String json, String hash) {
    }

    /**
     * 由字段表生成快照（字段顺序无关——{@link JsonCanonicalizer} 会按 UTF-8 字节序重排 key）。
     *
     * @param fields 快照字段（必须**恰好**是契约列出的全集，多一个键即缺陷）
     * @return 快照 JSON + 哈希
     */
    public static Snapshot of(Map<String, Object> fields) {
        String canonical = JsonCanonicalizer.canonicalize(com.wxxm.common.JsonSupport.toJson(fields));
        return new Snapshot(canonical, sha256Hex(canonical));
    }

    /**
     * 由已存在的 `snapshot_json` 复算哈希（`CONFIRM_QUOTE` / `send` 的防篡改校验）。
     *
     * @param snapshotJson 库里的 `snapshot_json`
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
