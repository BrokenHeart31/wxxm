package com.wxxm.unit;

import com.wxxm.service.attachment.AttachmentDigest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 流式摘要（`T-P317`）：一遍流过同时产出哈希 / 头字节 / 实际大小。
 *
 * <p>这组用例的目的是证明"流式"没有偷工减料：哈希必须与整块计算结果相同，
 * 头字节必须与首 N 字节相同，超限必须**提前中止**而不是读完再报错。
 */
@DisplayName("T-P317 流式摘要")
class AttachmentDigestTest {

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    @DisplayName("哈希与整块计算一致，头字节与首 12 字节一致，大小准确")
    void shouldMatchBulkHash() throws IOException {
        byte[] content = new byte[100 * 1024];
        new Random(42).nextBytes(content);

        AttachmentDigest.StreamDigest digest =
                AttachmentDigest.digest(new ByteArrayInputStream(content), 12, 10L * 1024 * 1024);

        assertThat(digest.sha256()).isEqualTo(sha256(content));
        assertThat(digest.sizeBytes()).isEqualTo(content.length);
        assertThat(digest.head()).isEqualTo(java.util.Arrays.copyOf(content, 12));
    }

    @Test
    @DisplayName("短内容：头字节按实际长度返回，不补零")
    void shouldReturnShortHeadForTinyContent() throws IOException {
        byte[] content = "%PDF".getBytes(StandardCharsets.UTF_8);

        AttachmentDigest.StreamDigest digest =
                AttachmentDigest.digest(new ByteArrayInputStream(content), 12, 1024);

        assertThat(digest.head()).hasSize(4);
        assertThat(digest.sizeBytes()).isEqualTo(4);
    }

    @Test
    @DisplayName("超限：提前中止并抛 SizeLimitExceeded（不读完剩余内容）")
    void shouldAbortWhenLimitExceeded() {
        byte[] content = new byte[4096];
        CountingStream stream = new CountingStream(content);

        assertThatThrownBy(() -> AttachmentDigest.digest(stream, 12, 1024))
                .isInstanceOf(AttachmentDigest.SizeLimitExceeded.class);
        // 64KB 缓冲一次读满 4096 就会超限；关键是它**没有**把后续内容继续消费掉
        assertThat(stream.consumed).isLessThanOrEqualTo(4096);
    }

    @Test
    @DisplayName("不关闭调用方的流（生命周期归调用方）")
    void shouldNotCloseCallerStream() throws IOException {
        boolean[] closed = {false};
        InputStream stream = new ByteArrayInputStream("data".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() {
                closed[0] = true;
            }
        };

        AttachmentDigest.digest(stream, 12, 1024);

        assertThat(closed[0]).isFalse();
    }

    /** 记录被消费字节数的流。 */
    private static final class CountingStream extends InputStream {
        private final byte[] data;
        private int pos;
        private long consumed;

        private CountingStream(byte[] data) {
            this.data = data;
        }

        @Override
        public int read() {
            if (pos >= data.length) {
                return -1;
            }
            consumed++;
            return data[pos++] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (pos >= data.length) {
                return -1;
            }
            int n = Math.min(len, data.length - pos);
            System.arraycopy(data, pos, b, off, n);
            pos += n;
            consumed += n;
            return n;
        }
    }
}
