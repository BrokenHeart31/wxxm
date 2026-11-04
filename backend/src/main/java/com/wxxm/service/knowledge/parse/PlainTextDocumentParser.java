package com.wxxm.service.knowledge.parse;

import com.wxxm.service.knowledge.KnowledgeFileType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * TXT / Markdown 解析（`T-P401`）。
 *
 * <p>Markdown 的 `#` 标题直接映射层级；表格（连续 `|` 行）独立成块；
 * 代码围栏整体当一个段落，避免把代码行拆碎。
 */
@Component
public class PlainTextDocumentParser implements DocumentParser {

    @Override
    public boolean supports(KnowledgeFileType type) {
        return type == KnowledgeFileType.TXT || type == KnowledgeFileType.MARKDOWN;
    }

    @Override
    public ParsedDocument parse(InputStream in, KnowledgeFileType type) throws IOException {
        // 严格解码：坏字节必须报错，不能静默替换成 U+FFFD 后把"乱码"当知识入库
        byte[] bytes = in.readAllBytes();
        String raw;
        try {
            raw = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes))
                    .toString();
        } catch (java.nio.charset.CharacterCodingException ex) {
            throw new IOException("文本不是合法 UTF-8，无法解析");
        }
        if (raw.startsWith("\uFEFF")) {
            raw = raw.substring(1);
        }
        BlockCollector collector = new BlockCollector();
        String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder paragraph = new StringBuilder();
        StringBuilder table = new StringBuilder();
        boolean inFence = false;
        for (String rawLine : lines) {
            String line = rawLine.replaceAll("[ \\t]+$", "");
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                flushParagraph(paragraph, collector);
                flushTable(table, collector);
                inFence = !inFence;
                continue;
            }
            if (inFence) {
                if (!paragraph.isEmpty()) {
                    paragraph.append('\n');
                }
                paragraph.append(line);
                continue;
            }
            if (trimmed.isEmpty()) {
                flushParagraph(paragraph, collector);
                flushTable(table, collector);
                continue;
            }
            if (isTableLine(trimmed)) {
                flushParagraph(paragraph, collector);
                if (!table.isEmpty()) {
                    table.append('\n');
                }
                table.append(trimmed);
                continue;
            }
            flushTable(table, collector);
            int mdLevel = markdownHeadingLevel(trimmed);
            int level = mdLevel > 0 ? mdLevel : TextSanitizer.headingLevel(trimmed);
            if (level > 0) {
                flushParagraph(paragraph, collector);
                collector.heading(trimmed.replaceFirst("^#{1,6}\\s+", ""), level, null);
                continue;
            }
            if (!paragraph.isEmpty()) {
                paragraph.append('\n');
            }
            paragraph.append(trimmed);
        }
        flushParagraph(paragraph, collector);
        flushTable(table, collector);
        return collector.finish(1);
    }

    private static int markdownHeadingLevel(String line) {
        int hashes = 0;
        while (hashes < line.length() && line.charAt(hashes) == '#') {
            hashes++;
        }
        if (hashes >= 1 && hashes <= 6 && hashes < line.length() && line.charAt(hashes) == ' ') {
            return hashes;
        }
        return 0;
    }

    private static boolean isTableLine(String line) {
        if (!line.startsWith("|") && !line.contains(" | ")) {
            return false;
        }
        int pipes = 0;
        for (int i = 0; i < line.length(); i++) {
            if (line.charAt(i) == '|') {
                pipes++;
            }
        }
        return pipes >= 2;
    }

    private static void flushParagraph(StringBuilder buffer, BlockCollector collector) {
        if (!buffer.isEmpty()) {
            collector.paragraph(buffer.toString(), null);
            buffer.setLength(0);
        }
    }

    private static void flushTable(StringBuilder buffer, BlockCollector collector) {
        if (!buffer.isEmpty()) {
            collector.table(buffer.toString(), null);
            buffer.setLength(0);
        }
    }
}
