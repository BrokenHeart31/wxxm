package com.wxxm.service.knowledge.chunk;

import com.wxxm.service.knowledge.parse.ParsedDocument;
import com.wxxm.service.knowledge.parse.TextSanitizer;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 结构感知分块（`T-P402`）。
 *
 * <p><b>不是定长截断</b>。规则按优先级：
 * <ol>
 *   <li><b>按章节分组</b>：标题变化即开新组，组内段落才允许合并；跨章节不合块（避免"型号 A 的步骤"
 *       与"型号 B 的注意事项"被拼到一起）；</li>
 *   <li><b>表格独立成块</b>：表格行不拆散；超长时按行切分并**重复表头**；</li>
 *   <li><b>段落优先完整</b>：只有单段超过上限才在句末切，并保留 {@code overlap} 重叠；</li>
 *   <li><b>父子块</b>：每个章节生成一个父块（`blockType=3`，只有标题与路径，不参与检索），
 *       子块用 {@code parentId} 指回去——检索命中子块时能带回"这是哪一章"。</li>
 * </ol>
 *
 * <p>参数默认值取自设计 32 §3.2：`maxChars=900`（约 600~800 token，兼容主流 embedding 模型
 * 的 512~8192 上限）、`overlap=120`、`tableMaxChars=1600`。过小的块会让 Top-K 被同一段的多片占满；
 * 过大则检索粒度变粗——900 是本项目样本文档上的折中值，可通过配置调整。
 */
@Component
public class ChunkSplitter {

    /** 子块最大字符数。 */
    private final int maxChars;
    /** 超长段落切分时的重叠字符数。 */
    private final int overlapChars;
    /** 表格块最大字符数。 */
    private final int tableMaxChars;

    public ChunkSplitter() {
        this(900, 120, 1600);
    }

    public ChunkSplitter(int maxChars, int overlapChars, int tableMaxChars) {
        this.maxChars = Math.max(200, maxChars);
        this.overlapChars = Math.max(0, Math.min(overlapChars, this.maxChars / 2));
        this.tableMaxChars = Math.max(this.maxChars, tableMaxChars);
    }

    /**
     * 分块。
     *
     * @param document 解析结果
     * @return 按原文顺序的块（含父块）；空文档返回空列表
     */
    public List<ChunkSpec> split(ParsedDocument document) {
        List<ChunkSpec> chunks = new ArrayList<>();
        Deque<Section> sections = new ArrayDeque<>();
        StringBuilder buffer = new StringBuilder();
        int[] range = new int[]{0, 0};
        // 页码要跟着"这一块的第一个段落"走。用一元素数组是因为 Java 没有 out 参数，
        // 而 flush 需要读到调用链上更新的值（旧实现直接用局部变量，永远是 null，见审测 P2-11）。
        Integer[] bufferPage = new Integer[]{null};
        int[] seq = new int[]{0};

        for (ParsedDocument.Block block : document.blocks()) {
            if (block.type() == ParsedDocument.BlockType.HEADING) {
                flush(chunks, buffer, range, bufferPage, sections, seq);
                String heading = block.text().trim();
                // 噪声标题（纯数字/单字）不单独成章：并入正文，避免制造空父块
                if (heading.length() < 2 || heading.matches("^\\d{1,3}$")) {
                    append(buffer, range, bufferPage, block, heading);
                    continue;
                }
                while (!sections.isEmpty() && sections.peek().level >= block.level()) {
                    sections.pop();
                }
                sections.push(new Section(block.level(), heading));
                String path = sectionPath(sections);
                chunks.add(new ChunkSpec(seq[0]++, 3, heading, path,
                        path + "\n" + heading, block.charStart(), block.charEnd(), block.pageNo(),
                        TextSanitizer.estimateTokens(path + heading)));
                continue;
            }
            if (block.type() == ParsedDocument.BlockType.TABLE) {
                flush(chunks, buffer, range, bufferPage, sections, seq);
                for (String piece : splitTable(block.text())) {
                    chunks.add(new ChunkSpec(seq[0]++, 2, currentHeading(sections), sectionPath(sections),
                            piece, block.charStart(), block.charEnd(), block.pageNo(),
                            TextSanitizer.estimateTokens(piece)));
                }
                continue;
            }
            // 正文：先看合并后是否超限
            int projected = buffer.length() + block.text().length() + 1;
            if (!buffer.isEmpty() && projected > maxChars) {
                flush(chunks, buffer, range, bufferPage, sections, seq);
            }
            if (block.text().length() > maxChars) {
                flush(chunks, buffer, range, bufferPage, sections, seq);
                for (Piece piece : splitLongText(block.text())) {
                    chunks.add(new ChunkSpec(seq[0]++, 1, currentHeading(sections), sectionPath(sections),
                            piece.text(), block.charStart() + piece.start(),
                            block.charStart() + piece.end(), block.pageNo(),
                            TextSanitizer.estimateTokens(piece.text())));
                }
                continue;
            }
            append(buffer, range, bufferPage, block, block.text());
        }
        flush(chunks, buffer, range, bufferPage, sections, seq);
        return chunks;
    }

    /**
     * 把一段正文并入当前块。
     *
     * <p>页码取**这一块的第一个段落**所在页：一个块如果跨了两页，报起始页比报 null 有用——
     * 读者至少要能翻到"从哪一页开始"。旧实现把页码参数丢掉，导致合并块的 `page_no` 恒为 NULL。
     *
     * @param buffer     缓冲
     * @param range      字符区间（原地更新）
     * @param bufferPage 当前块的页码（一元素数组，首段写入，后续段落不覆盖）
     * @param block      来源段落
     * @param text       追加的文本
     */
    private void append(StringBuilder buffer, int[] range, Integer[] bufferPage, ParsedDocument.Block block,
                        String text) {
        if (buffer.isEmpty()) {
            range[0] = block.charStart();
            range[1] = block.charEnd();
            bufferPage[0] = block.pageNo();
        } else {
            buffer.append('\n');
            range[1] = block.charEnd();
        }
        buffer.append(text);
    }

    private void flush(List<ChunkSpec> chunks, StringBuilder buffer, int[] range, Integer[] bufferPage,
                       Deque<Section> sections, int[] seq) {
        if (buffer.isEmpty()) {
            return;
        }
        String content = buffer.toString();
        chunks.add(new ChunkSpec(seq[0]++, 1, currentHeading(sections), sectionPath(sections),
                content, range[0], range[1], bufferPage[0], TextSanitizer.estimateTokens(content)));
        buffer.setLength(0);
        range[0] = 0;
        range[1] = 0;
        bufferPage[0] = null;
    }

    /**
     * 长段落按句末切分，保留重叠；切点找不到句号时按上限硬切（仍带重叠）。
     *
     * <p>返回的每一片都带**相对本段落的字符区间**：命中片段要靠它回到原文的准确位置，
     * 旧实现把所有切片都写成"整段落的区间"，点"定位原文"会跳到段落开头。
     */
    private List<Piece> splitLongText(String text) {
        List<Piece> pieces = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxChars);
            if (end < text.length()) {
                int sentence = lastSentenceEnd(text, start, end);
                if (sentence > start + maxChars / 2) {
                    end = sentence;
                }
            }
            int from = start;
            int to = end;
            while (from < to && Character.isWhitespace(text.charAt(from))) {
                from++;
            }
            while (to > from && Character.isWhitespace(text.charAt(to - 1))) {
                to--;
            }
            if (to > from) {
                pieces.add(new Piece(text.substring(from, to), from, to));
            }
            if (end >= text.length()) {
                break;
            }
            start = Math.max(end - overlapChars, start + 1);
        }
        return pieces;
    }

    /** 切片与其在本段落中的相对字符区间。 */
    private record Piece(String text, int start, int end) {
    }

    private static int lastSentenceEnd(String text, int from, int to) {
        for (int i = to - 1; i > from; i--) {
            char ch = text.charAt(i);
            if (ch == '。' || ch == '！' || ch == '？' || ch == '\n' || ch == '.' || ch == ';' || ch == '；') {
                return i + 1;
            }
        }
        return -1;
    }

    /** 表格超长：按行切，首行（表头）在每片重复。 */
    private List<String> splitTable(String table) {
        List<String> pieces = new ArrayList<>();
        String[] lines = table.split("\n");
        if (lines.length == 0) {
            return pieces;
        }
        String header = lines[0];
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (current.length() + line.length() + 1 > tableMaxChars && !current.isEmpty()) {
                pieces.add(current.toString());
                current.setLength(0);
                if (i > 0) {
                    current.append(header).append('\n');
                }
            }
            if (!current.isEmpty()) {
                current.append('\n');
            }
            current.append(line);
            if (current.length() >= tableMaxChars) {
                pieces.add(current.toString());
                current.setLength(0);
            }
        }
        if (!current.isEmpty()) {
            pieces.add(current.toString());
        }
        return pieces;
    }

    private static String currentHeading(Deque<Section> sections) {
        return sections.isEmpty() ? null : sections.peek().title;
    }

    private static String sectionPath(Deque<Section> sections) {
        if (sections.isEmpty()) {
            return null;
        }
        List<String> titles = new ArrayList<>();
        for (Section section : sections) {
            titles.add(section.title);
        }
        java.util.Collections.reverse(titles);
        String path = String.join(" > ", titles);
        return path.length() > 500 ? path.substring(0, 500) : path;
    }

    /**
     * 分块结果（尚未落库）。
     *
     * @param chunkNo      文档内序号（父块也占号）
     * @param blockType    1 正文 / 2 表格 / 3 章节父块
     * @param heading      最近的标题
     * @param sectionPath  章节路径
     * @param content      正文
     * @param charStart    原文起点
     * @param charEnd      原文终点
     * @param pageNo       页码（可空）
     * @param tokenEstimate 估算 token
     */
    public record ChunkSpec(int chunkNo, int blockType, String heading, String sectionPath, String content,
                            int charStart, int charEnd, Integer pageNo, int tokenEstimate) {
    }

    private record Section(int level, String title) {
    }
}
