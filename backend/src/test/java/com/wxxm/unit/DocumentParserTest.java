package com.wxxm.unit;

import com.wxxm.service.knowledge.KnowledgeFileType;
import com.wxxm.service.knowledge.parse.DocxDocumentParser;
import com.wxxm.service.knowledge.parse.ParsedDocument;
import com.wxxm.service.knowledge.parse.PdfDocumentParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实格式解析（`T-P401`）：用 PDFBox / POI **生成**文件再解析，而不是手写"假 PDF 字节"。
 *
 * <p>有限但明确的覆盖：PDF 两页 + 标题行 + 页码；DOCX 标题样式 + 段落 + 表格。
 * 扫描件（无文本层 PDF）不在覆盖内——那是 OCR 的职责，报告里如实标注。
 */
@DisplayName("T-P401 文档解析")
class DocumentParserTest {

    @Test
    @DisplayName("PDF：按页提取，标题可识别，页码正确")
    void shouldParsePdfWithPagesAndHeading() throws Exception {
        byte[] pdf;
        try (PDDocument document = new PDDocument()) {
            for (int i = 1; i <= 2; i++) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                    stream.beginText();
                    stream.setFont(PDType1Font.HELVETICA_BOLD, 14);
                    stream.newLineAtOffset(72, 720);
                    stream.showText("1." + i + " Troubleshooting screen flicker");
                    stream.endText();
                    stream.beginText();
                    stream.setFont(PDType1Font.HELVETICA, 11);
                    stream.newLineAtOffset(72, 690);
                    stream.showText("Check the display flex cable and reseat it carefully.");
                    stream.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            pdf = out.toByteArray();
        }

        ParsedDocument parsed = new PdfDocumentParser().parse(
                new ByteArrayInputStream(pdf), KnowledgeFileType.PDF);

        assertThat(parsed.pageCount()).isEqualTo(2);
        assertThat(parsed.blocks()).anyMatch(b -> b.type() == ParsedDocument.BlockType.HEADING
                && b.text().contains("Troubleshooting") && b.pageNo() == 1);
        assertThat(parsed.blocks()).anyMatch(b -> b.type() == ParsedDocument.BlockType.PARAGRAPH
                && b.text().contains("flex cable") && b.pageNo() == 2);
    }

    @Test
    @DisplayName("DOCX：标题样式映射层级，表格独立成块并保留表头")
    void shouldParseDocxHeadingAndTable() throws Exception {
        byte[] docx;
        try (XWPFDocument document = new XWPFDocument()) {
            var heading = document.createParagraph();
            heading.setStyle("Heading1");
            heading.createRun().setText("屏幕故障排查");
            var body = document.createParagraph();
            body.createRun().setText("先检查排线，再检查屏幕总成。");
            XWPFTable table = document.createTable(2, 2);
            table.getRow(0).getCell(0).setText("故障码");
            table.getRow(0).getCell(1).setText("含义");
            table.getRow(1).getCell(0).setText("E3");
            table.getRow(1).getCell(1).setText("温度异常");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            docx = out.toByteArray();
        }

        ParsedDocument parsed = new DocxDocumentParser().parse(
                new ByteArrayInputStream(docx), KnowledgeFileType.DOCX);

        assertThat(parsed.blocks()).anyMatch(b -> b.type() == ParsedDocument.BlockType.HEADING
                && b.level() == 1 && b.text().contains("屏幕故障"));
        assertThat(parsed.blocks()).anyMatch(b -> b.type() == ParsedDocument.BlockType.PARAGRAPH
                && b.text().contains("排线"));
        assertThat(parsed.blocks()).anyMatch(b -> b.type() == ParsedDocument.BlockType.TABLE
                && b.text().contains("故障码") && b.text().contains("E3"));
    }

    @Test
    @DisplayName("纯文本：空文档解析出 0 块（不伪造内容）")
    void shouldReturnNoBlocksForBlankText() throws Exception {
        ParsedDocument parsed = new com.wxxm.service.knowledge.parse.PlainTextDocumentParser()
                .parse(new ByteArrayInputStream("   \n\n".getBytes(StandardCharsets.UTF_8)),
                        KnowledgeFileType.TXT);
        assertThat(parsed.blocks()).isEmpty();
    }
}
