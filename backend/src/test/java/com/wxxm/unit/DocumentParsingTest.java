package com.wxxm.unit;

import com.wxxm.config.KnowledgeProperties;
import com.wxxm.service.knowledge.KnowledgeFileType;
import com.wxxm.service.knowledge.chunk.ChunkSplitter;
import com.wxxm.service.knowledge.parse.DocxDocumentParser;
import com.wxxm.service.knowledge.parse.ParsedDocument;
import com.wxxm.service.knowledge.parse.PdfDocumentParser;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PDF / DOCX 解析与分块（`P4` 四轮，审测 `P2-12` / `P2-11`）。
 *
 * <p>为什么必须有这组用例：二轮的检索评测语料 **22 篇全是 Markdown**，
 * PDF/DOCX 两条链路只有"能导入"的冒烟，没有结构断言——页码恒为 NULL、表格被拆散、
 * 标题识别退化，这些都不会被 Markdown 语料暴露出来。
 *
 * <p>PDF 用一个**运行时构造的最小多页 PDF**（不引入测试二进制），
 * DOCX 用 POI 现场生成（依赖本来就有，不新增）。
 */
class DocumentParsingTest {

    // ---------------------------------------------------------------- PDF

    /**
     * 构造一个 3 页的纯文本 PDF。
     *
     * @param pages 每页一段文字（ASCII；PDF 基础字体不含中文）
     * @return PDF 字节
     */
    private static byte[] pdf(String... pages) {
        StringBuilder objects = new StringBuilder();
        int kidsStart = 3;
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pages.length; i++) {
            kids.append(kidsStart + i * 2).append(" 0 R ");
        }
        objects.append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        objects.append("2 0 obj\n<< /Type /Pages /Kids [").append(kids).append("] /Count ")
                .append(pages.length).append(" >>\nendobj\n");
        int fontObject = 3 + pages.length * 2;
        for (int i = 0; i < pages.length; i++) {
            int pageObj = kidsStart + i * 2;
            int contentObj = pageObj + 1;
            String escaped = pages[i].replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)");
            String stream = "BT /F1 10 Tf 40 760 Td (" + escaped + ") Tj ET";
            objects.append(pageObj).append(" 0 obj\n<< /Type /Page /Parent 2 0 R ")
                    .append("/MediaBox [0 0 595 842] /Resources << /Font << /F1 ")
                    .append(fontObject).append(" 0 R >> >> /Contents ").append(contentObj)
                    .append(" 0 R >>\nendobj\n");
            objects.append(contentObj).append(" 0 obj\n<< /Length ").append(stream.length())
                    .append(" >>\nstream\n").append(stream).append("\nendstream\nendobj\n");
        }
        objects.append(fontObject)
                .append(" 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String header = "%PDF-1.4\n";
        byte[] body = objects.toString().getBytes(StandardCharsets.ISO_8859_1);
        out.writeBytes(header.getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(body);
        int xref = header.length() + body.length;
        StringBuilder tail = new StringBuilder();
        tail.append("xref\n0 1\n0000000000 65535 f \n");
        tail.append("trailer\n<< /Size 1 /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        out.writeBytes(tail.toString().getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    @Test
    @DisplayName("PDF：多页文本能解析，页面被逐页切块且带页码")
    void shouldParseMultiPagePdfWithPageNumbers() throws Exception {
        byte[] bytes = pdf(
                "Screen flicker diagnostic step one check the flex cable.",
                "Battery drain overview for the internal training manual.",
                "Charging port inspection checklist and cleaning procedure.");
        ParsedDocument parsed = new PdfDocumentParser().parse(new ByteArrayInputStream(bytes),
                KnowledgeFileType.PDF);

        assertThat(parsed.pageCount()).isEqualTo(3);
        assertThat(parsed.blocks()).isNotEmpty();
        assertThat(parsed.blocks()).extracting(ParsedDocument.Block::pageNo)
                .contains(1, 2, 3);
        assertThat(parsed.blocks().get(0).text()).contains("flicker");
    }

    @Test
    @DisplayName("PDF 分块：跨页合并的块保留起始页，不再恒为 NULL（P2-11 回归）")
    void shouldKeepPageNumberOnMergedChunk() throws Exception {
        byte[] bytes = pdf(
                "Battery drain overview for the internal training manual.",
                "Charging port inspection checklist and cleaning procedure reference.",
                "Display flicker troubleshooting step one check the flex cable seating.");
        ParsedDocument parsed = new PdfDocumentParser().parse(new ByteArrayInputStream(bytes),
                KnowledgeFileType.PDF);
        List<ChunkSplitter.ChunkSpec> chunks = new ChunkSplitter().split(parsed);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(chunk -> {
            if (chunk.blockType() != 3) {
                assertThat(chunk.pageNo()).as("合并块也应能追溯到起始页").isNotNull();
            }
        });
        // 页面顺序不应回退
        Integer previous = 0;
        for (ChunkSplitter.ChunkSpec chunk : chunks) {
            if (chunk.blockType() == 3 || chunk.pageNo() == null) {
                continue;
            }
            assertThat(chunk.pageNo()).isGreaterThanOrEqualTo(previous);
            previous = chunk.pageNo();
        }
    }

    @Test
    @DisplayName("PDF：超长段落切分后，每片的字符偏移指向自己的位置（不是整段）")
    void shouldGiveEachSplitPieceItsOwnOffsets() throws Exception {
        String longText = "Display flicker troubleshooting step. ".repeat(120); // > 900 字符
        byte[] bytes = pdf(longText);
        ParsedDocument parsed = new PdfDocumentParser().parse(new ByteArrayInputStream(bytes),
                KnowledgeFileType.PDF);
        List<ChunkSplitter.ChunkSpec> chunks = new ChunkSplitter().split(parsed);

        List<ChunkSplitter.ChunkSpec> body = chunks.stream().filter(c -> c.blockType() == 1).toList();
        assertThat(body).hasSizeGreaterThan(1);
        for (ChunkSplitter.ChunkSpec chunk : body) {
            assertThat(chunk.charEnd()).isGreaterThan(chunk.charStart());
            assertThat(chunk.charEnd() - chunk.charStart())
                    .isGreaterThanOrEqualTo(chunk.content().length());
        }
        // 第一片与最后一片必须落在不同位置（旧实现两片都写整段区间）
        assertThat(body.get(0).charStart()).isNotEqualTo(body.get(body.size() - 1).charStart());
    }

    // ---------------------------------------------------------------- DOCX

    private static byte[] docx() throws Exception {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph h1 = document.createParagraph();
            h1.setStyle("Heading1");
            XWPFRun run = h1.createRun();
            run.setText("Screen replacement SOP");

            XWPFParagraph body = document.createParagraph();
            body.createRun().setText("Heat the frame to 80 degrees before prying the panel.");

            XWPFParagraph h2 = document.createParagraph();
            h2.setStyle("Heading2");
            h2.createRun().setText("Quality checks");

            XWPFTable table = document.createTable(2, 2);
            table.getRow(0).getCell(0).setText("Item");
            table.getRow(0).getCell(1).setText("Result");
            table.getRow(1).getCell(0).setText("Touch");
            table.getRow(1).getCell(1).setText("Pass");

            document.write(out);
            return out.toByteArray();
        }
    }

    @Test
    @DisplayName("DOCX：标题按样式识别、正文成段、表格保留表头结构")
    void shouldParseDocxHeadingsAndTable() throws Exception {
        ParsedDocument parsed = new DocxDocumentParser().parse(new ByteArrayInputStream(docx()),
                KnowledgeFileType.DOCX);

        assertThat(parsed.blocks()).isNotEmpty();
        List<ParsedDocument.Block> headings = parsed.blocks().stream()
                .filter(block -> block.type() == ParsedDocument.BlockType.HEADING).toList();
        assertThat(headings).extracting(ParsedDocument.Block::text)
                .contains("Screen replacement SOP", "Quality checks");
        assertThat(headings.get(0).level()).isEqualTo(1);
        assertThat(headings.get(1).level()).isEqualTo(2);

        List<ParsedDocument.Block> tables = parsed.blocks().stream()
                .filter(block -> block.type() == ParsedDocument.BlockType.TABLE).toList();
        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).text()).contains("Item").contains("Touch").contains("Pass");
        // DOCX 没有稳定页码
        assertThat(parsed.blocks()).allSatisfy(block -> assertThat(block.pageNo()).isNull());
    }

    @Test
    @DisplayName("DOCX 分块：章节父块 + 子块，章节路径可回溯")
    void shouldSplitDocxIntoSectionTree() throws Exception {
        ParsedDocument parsed = new DocxDocumentParser().parse(new ByteArrayInputStream(docx()),
                KnowledgeFileType.DOCX);
        List<ChunkSplitter.ChunkSpec> chunks = new ChunkSplitter().split(parsed);

        assertThat(chunks.stream().anyMatch(c -> c.blockType() == 3)).isTrue();
        assertThat(chunks.stream().filter(c -> c.blockType() != 3))
                .allSatisfy(chunk -> assertThat(chunk.sectionPath()).isNotBlank());
        assertThat(chunks.stream().filter(c -> c.blockType() == 2).count())
                .as("表格应独立成块").isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("空 DOCX：解析结果为空，由上层判失败（不生成假 Chunk）")
    void shouldReturnEmptyForBlankDocx() throws Exception {
        byte[] blank;
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.createParagraph();
            document.write(out);
            blank = out.toByteArray();
        }
        ParsedDocument parsed = new DocxDocumentParser().parse(new ByteArrayInputStream(blank),
                KnowledgeFileType.DOCX);
        assertThat(parsed.blocks()).isEmpty();
        assertThat(new ChunkSplitter().split(parsed)).isEmpty();
    }

    @Test
    @DisplayName("默认分块参数与配置对象一致（maxChars=900 / overlap=120）")
    void shouldUseConfiguredChunkDefaults() {
        KnowledgeProperties properties = new KnowledgeProperties();
        assertThat(properties.getChunk().getMaxChars()).isEqualTo(900);
        assertThat(properties.getChunk().getOverlapChars()).isEqualTo(120);
        assertThat(new ChunkSplitter().split(new ParsedDocument(List.of(), 1, 0))).isEmpty();
    }
}
