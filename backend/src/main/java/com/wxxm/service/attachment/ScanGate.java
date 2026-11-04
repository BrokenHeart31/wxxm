package com.wxxm.service.attachment;

import com.wxxm.common.exception.AttachmentInfectedException;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ScanProtocolException;
import com.wxxm.common.exception.ScanTimeoutException;
import com.wxxm.common.exception.ScanUnavailableException;
import com.wxxm.service.attachment.scan.ScanInputException;
import com.wxxm.service.attachment.scan.ScanProvider;
import com.wxxm.service.attachment.scan.ScanResult;
import com.wxxm.service.attachment.scan.ScanStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

/**
 * 上传内容的"扫描 + 摘要"闸门（`T-P316` 抽出，`T-P401` 复用）。
 *
 * <p><b>为什么抽出来</b>：附件与知识文档是两条上传入口，但"内容必须先过扫描、再算哈希"的规则
 * 只能有一份实现。复制粘贴一份到知识库，下一次调整扫描语义（比如新增状态）就会漏改一处，
 * 而漏掉的那处正是"未扫描内容进入业务"。
 *
 * <p>语义与 `AttachmentService` 原来的内联实现一致：
 * <ul>
 *   <li>扫描与 SHA-256 共用一遍流（64KB 缓冲，堆占用与文件大小无关）；</li>
 *   <li>非 `CLEAN` → 抛 45xx（422/503），**调用方不得继续落盘或写库**；</li>
 *   <li>上传流中断 / 实读字节数与声明不一致 → `400`；</li>
 *   <li>日志只记结论、耗时、大小、哈希与业务上下文，不记文件名/内容/路径。</li>
 * </ul>
 */
@Component
public class ScanGate {

    private static final Logger log = LoggerFactory.getLogger(ScanGate.class);
    private static final int STREAM_BUFFER_BYTES = 64 * 1024;

    private final ScanProvider scanProvider;

    public ScanGate(ScanProvider scanProvider) {
        this.scanProvider = scanProvider;
    }

    /**
     * 扫描并计算 SHA-256。
     *
     * @param file    上传文件
     * @param context 业务上下文（进日志，如 `attachment` / `knowledge`）
     * @param bizType 业务类型（进日志；可为 null）
     * @return 内容哈希
     */
    public Result scan(MultipartFile file, String context, Integer bizType) {
        long declared = file.getSize();
        long startedAt = System.nanoTime();
        MessageDigest digest = newSha256();
        long actual;
        ScanResult result;
        try (InputStream raw = file.getInputStream();
             CountingInputStream counting = new CountingInputStream(
                     new BufferedInputStream(new DigestInputStream(raw, digest), STREAM_BUFFER_BYTES))) {
            result = scanProvider.scan(counting, declared);
            actual = counting.count();
        } catch (ScanInputException | IOException ex) {
            log.warn("上传读取中断 context={} bizType={} size={} reason={}", context, bizType, declared,
                    ex.getClass().getSimpleName());
            throw new BadRequestException("读取上传内容失败");
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        if (result == null) {
            log.error("扫描返回 null context={} provider={} bizType={} size={}",
                    context, scanProvider.provider(), bizType, declared);
            throw new ScanProtocolException();
        }
        if (!result.allowsStorage()) {
            log.warn("{} 扫描拒绝 status={} provider={} bizType={} size={} threat={} ms={} stored=false",
                    context, result.status(), scanProvider.provider(), bizType, declared,
                    result.threatName(), elapsedMs);
            throw reject(result);
        }
        if (actual != declared) {
            log.warn("{} 扫描字节数与声明不一致 context={} declared={} actual={}", context, bizType, declared, actual);
            throw new BadRequestException("读取上传内容失败");
        }
        String sha256 = HexFormat.of().formatHex(digest.digest());
        log.info("{} 扫描通过 context={} provider={} bizType={} size={} sha256={} ms={}",
                context, context, scanProvider.provider(), bizType, declared, sha256, elapsedMs);
        return new Result(sha256, actual);
    }

    /**
     * 把扫描结论翻译成 HTTP 语义明确的异常（`ADR-0069`）。
     *
     * @param result 非 CLEAN 结论
     * @return 对应异常
     */
    public static RuntimeException reject(ScanResult result) {
        if (result.status() == ScanStatus.INFECTED) {
            return new AttachmentInfectedException(result.threatName());
        }
        if (result.status() == ScanStatus.UNAVAILABLE) {
            return new ScanUnavailableException();
        }
        if (result.status() == ScanStatus.TIMEOUT) {
            return new ScanTimeoutException();
        }
        // ERROR（以及任何将来新增的非 CLEAN 值）：结论不可信 → 拒绝，绝不回退放行
        return new ScanProtocolException();
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }

    /**
     * 扫描结果。
     *
     * @param sha256 内容 SHA-256
     * @param size   实读字节数（等于声明）
     */
    public record Result(String sha256, long size) {
    }

    /** 计数流：统计真正交给扫描器的字节数（放在缓冲流外层）。 */
    private static final class CountingInputStream extends FilterInputStream {

        private long count;

        private CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                count++;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) {
                count += read;
            }
            return read;
        }

        long count() {
            return count;
        }
    }
}
