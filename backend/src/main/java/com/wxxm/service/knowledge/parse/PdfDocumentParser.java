package com.wxxm.service.knowledge.parse;

import com.wxxm.service.knowledge.KnowledgeFileType;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

/**
 * PDF 文本层解析（`T-P401`）。
 *
 * <p><b>能力边界（如实声明）</b>：只读**文本层**。扫描件（纯图片 PDF）解析结果为 0 块，
 * 会被上层判为"无可提取文本"并给出明确原因，**不会**生成空知识的占位块。OCR 不在本轮。
 *
 * <p>页码直接从 PDFBox 的页循环得到，所以 chunk 能带 `page_no`——这是扫描件之外最有价值的
 * 溯源信息（"见手册第 42 页"）。
 *
 * <p>标题识别策略：先用行级正则（`第X章` / `1.2` / `一、`），PDF 的字体大小不在本实现里使用——
 * PDFBox 的 `PDFTextStripper` 不暴露字号，取字号需要自定义 stripper，收益（更准的标题）
 * 与成本（复杂、脆弱）不成比例，本轮用正则 + 短行阈值。
 */
@Component
public class PdfDocumentParser implements DocumentParser {

    /** 单行视为表格行的最小分隔符数量。 */
    private static final int TABLE_SEPARATOR_MIN = 2;

    @Override
    public boolean supports(KnowledgeFileType type) {
        return type == KnowledgeFileType.PDF;
    }

    @Override
    public ParsedDocument parse(InputStream in, KnowledgeFileType type) throws IOException {
        try (PDDocument document = PDDocument.load(in)) {
            int pages = document.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            BlockCollector collector = new BlockCollector();
            for (int page = 1; page <= pages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                feed(stripper.getText(document), page, collector);
            }
            return collector.finish(pages);
        }
    }

    /** 按行切块：标题独立、连续正文合并、连续表格行合并。 */
    private static void feed(String pageText, int pageNo, BlockCollector collector) {
        String[] lines = pageText.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder paragraph = new StringBuilder();
        StringBuilder table = new StringBuilder();
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                flushParagraph(paragraph, pageNo, collector);
                flushTable(table, pageNo, collector);
                continue;
            }
            if (isTableLine(line)) {
                flushParagraph(paragraph, pageNo, collector);
                if (!table.isEmpty()) {
                    table.append('\n');
                }
                table.append(line);
                continue;
            }
            flushTable(table, pageNo, collector);
            int level = TextSanitizer.headingLevel(line);
            if (level > 0) {
                flushParagraph(paragraph, pageNo, collector);
                collector.heading(line, level, pageNo);
                continue;
            }
            if (!paragraph.isEmpty()) {
                paragraph.append(joinSeparator(paragraph, line));
            }
            paragraph.append(line);
        }
        flushParagraph(paragraph, pageNo, collector);
        flushTable(table, pageNo, collector);
    }

    /** 中文之间不加空格；英文/数字之间需要空格，否则单词会粘连。 */
    private static String joinSeparator(StringBuilder existing, String next) {
        char last = existing.charAt(existing.length() - 1);
        char first = next.charAt(0);
        if (isCjk(last) || isCjk(first)) {
            return "";
        }
        return " ";
    }

    private static boolean isCjk(char ch) {
        return ch >= 0x4E00 && ch <= 0x9FFF;
    }

    private static boolean isTableLine(String line) {
        int separators = 0;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '|' || ch == '\t') {
                separators++;
            }
        }
        return separators >= TABLE_SEPARATOR_MIN && line.length() < 400;
    }

    private static void flushParagraph(StringBuilder buffer, int pageNo, BlockCollector collector) {
        if (!buffer.isEmpty()) {
            collector.paragraph(buffer.toString(), pageNo);
            buffer.setLength(0);
        }
    }

    private static void flushTable(StringBuilder buffer, int pageNo, BlockCollector collector) {
        if (!buffer.isEmpty()) {
            collector.table(buffer.toString(), pageNo);
            buffer.setLength(0);
        }
    }
}
