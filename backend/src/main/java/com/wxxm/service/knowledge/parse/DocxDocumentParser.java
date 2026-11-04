package com.wxxm.service.knowledge.parse;

import com.wxxm.service.knowledge.KnowledgeFileType;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DOCX 解析（`T-P401`）：按 body 顺序读段落与表格，保留标题样式与表格结构。
 *
 * <p>与 PDF 的差别：DOCX 有**样式**（`Heading1`/`标题 1`），所以标题判定优先用样式，
 * 样式缺失时才退回文本正则。表格按行拍平成 `a | b | c`，保留表头——这是"表格独立成块"
 * 的前提（把表格拆成散句会丢掉列语义）。
 *
 * <p>页码：DOCX 没有稳定页码（分页由渲染器决定），`page_no` 一律 NULL；
 * 溯源靠 `section_path` + 字符偏移。
 */
@Component
public class DocxDocumentParser implements DocumentParser {

    private static final Pattern STYLE_HEADING =
            Pattern.compile("(?i)^(?:heading|标题)\\s*([1-6])?$");
    private static final Pattern STYLE_NUMBER = Pattern.compile("^([1-6])$");

    @Override
    public boolean supports(KnowledgeFileType type) {
        return type == KnowledgeFileType.DOCX;
    }

    @Override
    public ParsedDocument parse(InputStream in, KnowledgeFileType type) throws IOException {
        try (XWPFDocument document = new XWPFDocument(in)) {
            BlockCollector collector = new BlockCollector();
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    appendParagraph(paragraph, collector);
                } else if (element instanceof XWPFTable table) {
                    appendTable(table, collector);
                }
            }
            return collector.finish(1);
        } catch (org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException | java.util.zip.ZipException ex) {
            throw new IOException("DOCX 结构无法识别（可能只是改了扩展名的其它文件）", ex);
        }
    }

    private static void appendParagraph(XWPFParagraph paragraph, BlockCollector collector) {
        String text = paragraph.getText();
        if (text == null || text.isBlank()) {
            return;
        }
        int level = headingLevel(paragraph.getStyle(), text.trim());
        if (level > 0) {
            collector.heading(text.trim(), level, null);
        } else {
            collector.paragraph(text, null);
        }
    }

    /** 样式优先；样式为空/自定义时退回文本正则（例如手工排版的"一、"）。 */
    private static int headingLevel(String style, String text) {
        if (style != null && !style.isBlank()) {
            String normalized = style.trim();
            Matcher heading = STYLE_HEADING.matcher(normalized);
            if (heading.matches()) {
                String digit = heading.group(1);
                return digit == null ? 1 : Integer.parseInt(digit);
            }
            Matcher number = STYLE_NUMBER.matcher(normalized);
            if (number.matches()) {
                return Integer.parseInt(number.group(1));
            }
        }
        return TextSanitizer.headingLevel(text);
    }

    private static void appendTable(XWPFTable table, BlockCollector collector) {
        StringBuilder builder = new StringBuilder();
        for (XWPFTableRow row : table.getRows()) {
            StringBuilder line = new StringBuilder();
            for (XWPFTableCell cell : row.getTableCells()) {
                String cellText = cell.getText();
                if (!line.isEmpty()) {
                    line.append(" | ");
                }
                line.append(cellText == null ? "" : cellText.replace("\n", " ").trim());
            }
            String trimmed = line.toString().trim();
            if (trimmed.isEmpty() || "|".equals(trimmed)) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append('\n');
            }
            builder.append(trimmed);
        }
        if (!builder.isEmpty()) {
            collector.table(builder.toString(), null);
        }
    }

    /** 供测试/日志使用：DOCX 的 MIME 常量。 */
    public static String mime() {
        return KnowledgeFileType.DOCX.mime().toLowerCase(Locale.ROOT);
    }
}
