package com.wxxm.service.attachment;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 附件摘要计算（`T-P317`）：**流式** SHA-256 + 头字节捕获 + 字节计数，一遍读完。
 *
 * <p>抽取前的写法是 `file.getBytes()` 把整个文件读进 `byte[]` 再算哈希：
 * 10MB 上限之下勉强可用，但那是**上限**在保护内存，不是代码在保护内存；
 * 一旦契约放宽（或有人绕过 `FileSignature` 直接调存储），先把整个文件读进堆就是在等 OOM。
 *
 * <p>这里一遍流完成三件事，内存占用恒定为 64KB：
 * <ol>
 *   <li>算 SHA-256（内容寻址键的一半由它决定）；</li>
 *   <li>捕获前 {@code headBytes} 字节（给 {@link FileSignature#sniff} 判类型）；</li>
 *   <li>计实际字节数（与客户端声明的 {@code getSize()} 对账）。</li>
 * </ol>
 *
 * <p>**不关闭传入的流**：流的生命周期归调用方（与 {@link AttachmentStorage} 的约定一致）。
 */
public final class AttachmentDigest {

    /** 读取缓冲：64KB 是"堆友好"与"系统调用次数"的折中，不随文件大小变化。 */
    private static final int BUFFER_BYTES = 64 * 1024;

    private AttachmentDigest() {
    }

    /**
     * 单遍摘要结果。
     *
     * @param sha256    小写 hex
     * @param head      实际读到的前若干字节（不足则按实际长度）
     * @param sizeBytes 实际字节数
     */
    public record StreamDigest(String sha256, byte[] head, long sizeBytes) {
    }

    /**
     * 一遍读完流，返回摘要 / 头字节 / 字节数。
     *
     * @param in        内容流（**不关闭**）
     * @param headBytes 需要保留的头字节数（>= 0；不足时按实际长度）
     * @param maxBytes  允许的最大字节数（超出立即中止，不把剩余内容读完）
     * @return 摘要结果
     * @throws SizeLimitExceeded 实际字节数超过 {@code maxBytes}
     * @throws IOException       读取失败
     */
    public static StreamDigest digest(InputStream in, int headBytes, long maxBytes) throws IOException {
        MessageDigest md = newSha256();
        byte[] buffer = new byte[BUFFER_BYTES];
        byte[] head = new byte[Math.max(headBytes, 0)];
        int headFilled = 0;
        long total = 0;
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (n == 0) {
                continue;
            }
            total += n;
            if (total > maxBytes) {
                throw new SizeLimitExceeded(maxBytes);
            }
            md.update(buffer, 0, n);
            if (headFilled < head.length) {
                int take = Math.min(n, head.length - headFilled);
                System.arraycopy(buffer, 0, head, headFilled, take);
                headFilled += take;
            }
        }
        byte[] actualHead = headFilled == head.length ? head : java.util.Arrays.copyOf(head, headFilled);
        return new StreamDigest(HexFormat.of().formatHex(md.digest()), actualHead, total);
    }

    /**
     * 字节数组的 SHA-256（小写 hex）。仅用于小对象（如已落内存的配置串），不要用它处理附件内容。
     *
     * @param bytes 字节
     * @return 小写 hex
     */
    public static String sha256Hex(byte[] bytes) {
        return HexFormat.of().formatHex(newSha256().digest(bytes));
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }

    /** 实际字节数超过调用方给出的上限（**不是** IO 故障，业务层应转 `400`）。 */
    public static class SizeLimitExceeded extends IOException {
        private final long maxBytes;

        public SizeLimitExceeded(long maxBytes) {
            super("内容超过上限 " + maxBytes + " 字节");
            this.maxBytes = maxBytes;
        }

        public long maxBytes() {
            return maxBytes;
        }
    }
}
