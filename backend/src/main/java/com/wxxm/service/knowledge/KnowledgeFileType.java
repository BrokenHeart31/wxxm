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

    /** 纯文本没有魔数：至少要"像文本"（无 NUL、UTF-8 可解码）。 */
    private static void requireLooksLikeText(byte[] head, String label) {
        for (byte b : head) {
            if (b == 0) {
                throw new BadRequestException(label + " 内容含二进制字节，拒绝导入");
            }
        }
        String decoded = new String(head, StandardCharsets.UTF_8);
        if (decoded.indexOf('\uFFFD') >= 0) {
            throw new BadRequestException(label + " 不是合法 UTF-8 文本");
        }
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
