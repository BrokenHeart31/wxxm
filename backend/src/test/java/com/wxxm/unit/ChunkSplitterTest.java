package com.wxxm.unit;

import com.wxxm.service.knowledge.KnowledgeFileType;
import com.wxxm.service.knowledge.chunk.ChunkSplitter;
import com.wxxm.service.knowledge.parse.ParsedDocument;
import com.wxxm.service.knowledge.parse.PlainTextDocumentParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 结构感知分块（`T-P402`）。
 *
 * <p>断言的是**结构性质**，不是"块数等于几"：块数会随参数调整变化，
 * 而"跨章节不合并""表格不拆散""超长段有重叠""噪声标题不建父块"是设计承诺。
 */
@DisplayName("T-P402 结构感知分块")
class ChunkSplitterTest {

    private final PlainTextDocumentParser parser = new PlainTextDocumentParser();
    private final ChunkSplitter splitter = new ChunkSplitter(300, 60, 500);

    private List<ChunkSplitter.ChunkSpec> split(String markdown) throws Exception {
        ParsedDocument parsed = parser.parse(
                new ByteArrayInputStream(markdown.getBytes(StandardCharsets.UTF_8)), KnowledgeFileType.MARKDOWN);
        return splitter.split(parsed);
    }

    @Test
    @DisplayName("标题生成父块，正文成为带章节路径的子块")
    void shouldCreateParentChunksPerSection() throws Exception {
        List<ChunkSplitter.ChunkSpec> chunks = split("""
                # 屏幕故障
                屏幕闪烁通常由排线接触不良引起。

                ## 排查步骤
                1. 断开电池。
                2. 重新插拔排线。
                """);

        assertThat(chunks).anyMatch(c -> c.blockType() == 3 && "屏幕故障".equals(c.heading()));
        assertThat(chunks).anyMatch(c -> c.blockType() == 1 && c.sectionPath() != null
                && c.sectionPath().contains("屏幕故障"));
        // 父块不参与检索：它没有向量，内容只有标题与路径
        assertThat(chunks.stream().filter(c -> c.blockType() == 3))
                .allMatch(c -> c.content().contains("屏幕故障"));
    }

    @Test
    @DisplayName("跨章节不合并：两段短文本各自成块")
    void shouldNotMergeAcrossSections() throws Exception {
        List<ChunkSplitter.ChunkSpec> chunks = split("""
                # 型号 A
                更换屏幕总成。

                # 型号 B
                更换主板。
                """);

        List<String> contents = chunks.stream().filter(c -> c.blockType() == 1)
                .map(ChunkSplitter.ChunkSpec::content).toList();
        assertThat(contents).anyMatch(text -> text.contains("屏幕总成") && !text.contains("主板"));
        assertThat(contents).anyMatch(text -> text.contains("主板") && !text.contains("屏幕总成"));
    }

    @Test
    @DisplayName("表格独立成块，且保留行结构（不拆成散句）")
    void shouldKeepTableAsOneChunk() throws Exception {
        List<ChunkSplitter.ChunkSpec> chunks = split("""
                # 故障码
                | 代码 | 含义 | 处理 |
                | E3 | 温度异常 | 检查风扇 |
                | E5 | 电压异常 | 检查电池 |
                """);

        List<ChunkSplitter.ChunkSpec> tables = chunks.stream().filter(c -> c.blockType() == 2).toList();
        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).content()).contains("| 代码 | 含义 | 处理 |").contains("E3");
    }

    @Test
    @DisplayName("超长段落按句切分并保留重叠，单块不超过上限")
    void shouldSplitLongParagraphWithOverlap() throws Exception {
        String sentence = "检查排线连接是否牢固并重新插拔。";
        String longParagraph = sentence.repeat(40);
        List<ChunkSplitter.ChunkSpec> chunks = split("# 长文\n" + longParagraph);

        List<ChunkSplitter.ChunkSpec> body = chunks.stream().filter(c -> c.blockType() == 1).toList();
        assertThat(body.size()).isGreaterThan(1);
        assertThat(body).allMatch(c -> c.content().length() <= 300);
        // 相邻块存在重叠（前一块结尾出现在后一块开头附近）
        String firstTail = body.get(0).content().substring(Math.max(0, body.get(0).content().length() - 20));
        assertThat(body.get(1).content()).contains(firstTail);
    }

    @Test
    @DisplayName("噪声标题（纯数字）不建父块，并入正文")
    void shouldIgnoreNoiseHeadings() throws Exception {
        List<ChunkSplitter.ChunkSpec> chunks = split("""
                # 正文
                第一段。
                12
                第二段。
                """);

        assertThat(chunks.stream().filter(c -> c.blockType() == 3))
                .noneMatch(c -> "12".equals(c.heading()));
    }

    @Test
    @DisplayName("空文档不产生任何块（不允许伪造知识片段）")
    void shouldReturnEmptyForBlankDocument() throws Exception {
        assertThat(split("   \n\n  ")).isEmpty();
    }
}
