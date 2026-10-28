package com.wxxm.service;

import com.wxxm.common.JsonCanonicalizer;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 幂等横切**纯逻辑层**（骨架期不挂任何端点，ADR-0047 第 3 条）。
 *
 * <p>只做两件事：
 * <ol>
 *   <li>request_hash 规范化：SHA-256(method \n path \n 规范化 body)（ADR-0044 / 09 第 3.24 节）</li>
 *   <li>重放判定：同键同 hash + SUCCEEDED -> 回放；同键同 hash + PROCESSING -> 409 可重试；
 *       同键不同 hash -> 422 不可重试</li>
 * </ol>
 * 真正入库（INSERT .. ON DUPLICATE KEY / 唯一索引锁等待）由端点在 B 批落地时接线。
 */
@Service
public class IdempotencyService {

    /** idempotency_record.status 的既定值（V8）。 */
    public static final int STATUS_PROCESSING = 1;
    public static final int STATUS_SUCCEEDED = 2;
    public static final int STATUS_FAILED = 3;

    public enum Decision {
        /** 无既有记录：正常执行。 */
        NEW,
        /** 同键同 hash 且已成功：回放首次响应，不执行业务。 */
        REPLAY,
        /** 同键同 hash 但仍在处理：HTTP 409 + Retry-After。 */
        IN_PROGRESS,
        /** 同键不同 hash：HTTP 422，客户端缺陷。 */
        KEY_REUSED
    }

    public String requestHash(String method, String path, String rawBodyJson) {
        String canonicalBody = JsonCanonicalizer.canonicalize(rawBodyJson);
        String input = (method == null ? "" : method.toUpperCase(Locale.ROOT)) + "\n"
                + (path == null ? "" : path) + "\n" + canonicalBody;
        return sha256Hex(input);
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    /**
     * 重放分支判定（09 第 3.24 节表）。
     *
     * @param existingRequestHash 既有记录 hash；null 表示无记录
     * @param existingStatus      既有记录 status（1/2/3）
     * @param currentRequestHash  本次请求 hash
     */
    public Decision decide(String existingRequestHash, Integer existingStatus, String currentRequestHash) {
        if (existingRequestHash == null) {
            return Decision.NEW;
        }
        if (!existingRequestHash.equals(currentRequestHash)) {
            return Decision.KEY_REUSED;
        }
        if (existingStatus != null && existingStatus == STATUS_SUCCEEDED) {
            return Decision.REPLAY;
        }
        // status=1 按契约等待重试；status=3 (FAILED) 按设计不落库（只落成功，ADR-0040），
        // 若真的出现则保守按"处理中"处理，避免误回放一次没有响应体的记录。
        return Decision.IN_PROGRESS;
    }
}
