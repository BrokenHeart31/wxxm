package com.wxxm.unit;

import com.wxxm.common.exception.BadRequestException;
import com.wxxm.service.knowledge.KnowledgeFileType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 知识文档类型嗅探（`T-P401`；本用例来自 P4 二轮的真实缺陷）。
 *
 * <p>缺陷回顾：`requireLooksLikeText` 直接 `new String(head512, UTF_8)` 再看有没有 U+FFFD。
 * 512 不是 3 的倍数，截断点常常落在一个汉字中间，于是**纯中文文档有约 1/3 概率被 400 拒绝**。
 * 评测语料 22 篇里 16 篇中招，而文件本身完全正常。
 */
class KnowledgeFileTypeTest {

    @Test
    @DisplayName("512 字节截断落在汉字中间时仍然接受（这是真 bug，不是边角料）")
    void shouldAcceptHeadTruncatedInsideMultiByteChar() {
        // "维" = E7 BB B4（3 字节）。200 个 = 600 字节；前 512 字节必然切在字符中间
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            text.append("维");
        }
        byte[] all = text.toString().getBytes(StandardCharsets.UTF_8);
        byte[] head = new byte[512];
        System.arraycopy(all, 0, head, 0, 512);
        assertThat((head[510] & 0xC0)).as("截断处确实是多字节字符的前缀").isEqualTo(0xC0);

        assertThat(KnowledgeFileType.sniff(head, "manual.md")).isEqualTo(KnowledgeFileType.MARKDOWN);
    }

    @Test
    @DisplayName("截断点落在 1/2/3 字节边界都能接受")
    void shouldAcceptEveryTruncationBoundary() {
        byte[] all = "屏幕出现彩色竖线并伴随闪烁，需要检查排线".repeat(40).getBytes(StandardCharsets.UTF_8);
        for (int length : new int[]{510, 511, 512, 513}) {
            byte[] head = new byte[length];
            System.arraycopy(all, 0, head, 0, length);
            assertThat(KnowledgeFileType.sniff(head, "note.md"))
                    .as("length=%d", length)
                    .isEqualTo(KnowledgeFileType.MARKDOWN);
        }
    }

    @Test
    @DisplayName("真正非法的 UTF-8 仍然拒绝（不能因为放宽截断就把坏文件放进来）")
    void shouldRejectGenuinelyInvalidUtf8() {
        byte[] head = new byte[]{'#', ' ', 'a', (byte) 0xFF, (byte) 0xFE, 'b'};
        assertThatThrownBy(() -> KnowledgeFileType.sniff(head, "bad.md"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("UTF-8");
    }

    @Test
    @DisplayName("含 NUL 的二进制内容拒绝")
    void shouldRejectBinaryWithNul() {
        byte[] head = new byte[]{'a', 'b', 0, 'c', 'd'};
        assertThatThrownBy(() -> KnowledgeFileType.sniff(head, "x.txt"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("二进制");
    }

    @Test
    @DisplayName("PDF / DOCX 仍按魔数识别，非白名单扩展名拒绝")
    void shouldKeepMagicBasedDetection() {
        assertThat(KnowledgeFileType.sniff("%PDF-1.7 xx".getBytes(StandardCharsets.US_ASCII), "a.pdf"))
                .isEqualTo(KnowledgeFileType.PDF);
        assertThat(KnowledgeFileType.sniff(new byte[]{'P', 'K', 3, 4, 20, 0}, "a.docx"))
                .isEqualTo(KnowledgeFileType.DOCX);
        assertThatThrownBy(() -> KnowledgeFileType.sniff("# hi".getBytes(StandardCharsets.UTF_8), "a.exe"))
                .isInstanceOf(BadRequestException.class);
    }
}
