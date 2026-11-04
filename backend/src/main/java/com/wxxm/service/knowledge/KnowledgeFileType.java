package com.wxxm.service.knowledge;

import com.wxxm.common.exception.BadRequestException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 知识文档的类型白名单与嗅探（`T-P401`）。
 *
 * <p><b>为什么不用 `FileSignature`</b>：附件白名单是"图片 + PDF"，知识文档是"PDF + DOCX + 纯文本"，
 * 两者是**不同的业务策略**；把 DOCX 塞进附件白名单会让"附件可下载 docx"成为既成事实。
 * 但判定方法沿用同一条纪律：**只信字节，不全信扩展名**（扩展名只用于纯文本的兜底，
 * 因为纯文本没有魔数）。
 *
 * <p>上限仍沿用 `FileSignature.MAX_SIZE_BYTES`（10MB），本轮不放宽。
 */
public enum KnowledgeFileType {

    PDF("application/pdf", ".pdf"),
    DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx"),
    TXT("text/plain", ".txt"),
    MARKDOWN("text/markdown", ".md");

    private final String mime;
    private final String extension;

    KnowledgeFileType(String mime, String extension) {
        this.mime = mime;
        this.extension = extension;
    }

    public String mime() {
        return mime;
    }

    public String extension() {
        return extension;
    }

    /**
     * 嗅探类型。
     *
     * @param head     文件头（建议前 512 字节）
     * @param fileName 原始文件名（仅纯文本用扩展名兜底）
     * @return 类型
     * @throws BadRequestException 不在白名单
     */
    public static KnowledgeFileType sniff(byte[] head, String fileName) {
        if (head == null || head.length < 4) {
            throw new BadRequestException("文件内容过短，无法识别类型");
        }
        // PDF: %PDF-
        if (head[0] == '%' && head[1] == 'P' && head[2] == 'D' && head[3] == 'F') {
            return PDF;
        }
        // DOCX（以及任何 OOXML）：ZIP 魔数 PK\x03\x04；真正的 docx 结构在解析阶段复核
        if (head[0] == 'P' && head[1] == 'K' && (head[2] & 0xFF) == 0x03 && (head[3] & 0xFF) == 0x04) {
            return DOCX;
        }
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) {
            requireLooksLikeText(head, "Markdown");
            return MARKDOWN;
        }
        if (lower.endsWith(".txt")) {
            requireLooksLikeText(head, "TXT");
            return TXT;
        }
        throw new BadRequestException("仅支持 PDF / DOCX / TXT / Markdown 知识文档");
    }

    /**
     * 纯文本没有魔数：至少要"像文本"（无 NUL、UTF-8 可解码）。
     *
     * <p><b>为什么不能直接 `new String(head, UTF_8)` 再看有没有 U+FFFD</b>：
     * `head` 是**前 512 字节**的切片，截断点很可能落在一个 3 字节汉字中间
     * （512 % 3 ≠ 0），于是任何一个纯中文文档都有约 1/3 的概率被判成"不是合法 UTF-8"。
     * 这个缺陷在 P4 二轮跑评测语料时暴露：22 篇里 16 篇被 400 拒绝，而文件本身完全正常。
     * 正确做法是"校验到最后一个完整字符"，只允许**末尾**是不完整的截断序列。
     */
    private static void requireLooksLikeText(byte[] head, String label) {
        for (byte b : head) {
            if (b == 0) {
                throw new BadRequestException(label + " 内容含二进制字节，拒绝导入");
            }
        }
        if (!isUtf8Prefix(head)) {
            throw new BadRequestException(label + " 不是合法 UTF-8 文本");
        }
    }

    /**
     * 是否为合法的 UTF-8 前缀（允许末尾是被 512 字节截断的不完整字符）。
     *
     * @param bytes 字节
     * @return true = 除末尾截断外均为合法 UTF-8
     */
    static boolean isUtf8Prefix(byte[] bytes) {
        int i = 0;
        while (i < bytes.length) {
            int first = bytes[i] & 0xFF;
            if (first < 0x80) {
                i++;
                continue;
            }
            int need;
            int minCodePoint;
            if ((first & 0xE0) == 0xC0) {
                need = 1;
                minCodePoint = 0x80;
            } else if ((first & 0xF0) == 0xE0) {
                need = 2;
                minCodePoint = 0x800;
            } else if ((first & 0xF8) == 0xF0) {
                need = 3;
                minCodePoint = 0x10000;
            } else {
                return false;
            }
            if (i + need >= bytes.length) {
                // 末尾被截断：剩下的字节必须都是合法续字节（10xxxxxx），否则是真的坏数据
                for (int k = i + 1; k < bytes.length; k++) {
                    if ((bytes[k] & 0xC0) != 0x80) {
                        return false;
                    }
                }
                return true;
            }
            int codePoint = first & (0x3F >> need);
            for (int k = 1; k <= need; k++) {
                int next = bytes[i + k] & 0xFF;
                if ((next & 0xC0) != 0x80) {
                    return false;
                }
                codePoint = (codePoint << 6) | (next & 0x3F);
            }
            if (codePoint < minCodePoint || codePoint > 0x10FFFF
                    || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
                return false;
            }
            i += need + 1;
        }
        return true;
    }

    /**
     * 校验客户端声明的 MIME 与嗅探结果一致（声明为空则放行，与附件同一口径）。
     *
     * @param declared 客户端声明
     * @param actual   嗅探结果
     * @throws BadRequestException 声明与内容不符
     */
    public static void requireDeclaredMatches(String declared, KnowledgeFileType actual) {
        if (declared == null || declared.isBlank()) {
            return;
        }
        String normalized = declared.toLowerCase(Locale.ROOT).trim();
        int semicolon = normalized.indexOf(';');
        if (semicolon >= 0) {
            normalized = normalized.substring(0, semicolon).trim();
        }
        // 纯文本的两个 MIME 互相兼容；其余必须精确一致
        boolean textPair = (actual == TXT || actual == MARKDOWN)
                && (normalized.equals("text/plain") || normalized.equals("text/markdown"));
        if (!textPair && !actual.mime().equals(normalized)) {
            throw new BadRequestException("文件内容与声明的类型不一致");
        }
    }
}
