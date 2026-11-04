package com.wxxm.service.knowledge.parse;

import java.util.ArrayList;
import java.util.List;

/**
 * 块收集器（内部工具）：统一维护"清洗后全文"的字符偏移。
 *
 * <p>偏移必须**连续且可复现**：同一份文件解析两次得到相同的 `charStart/charEnd`，
 * 否则"原文位置"就只是装饰。块之间用 `\n\n` 连接，游标按实际写入长度推进。
 */
final class BlockCollector {

    private final List<ParsedDocument.Block> blocks = new ArrayList<>();
    private int cursor;

    void add(ParsedDocument.BlockType type, String rawText, int level, Integer pageNo) {
        String text = TextSanitizer.clean(rawText);
        if (text.isBlank()) {
            return;
        }
        int start = cursor;
        int end = start + text.length();
        blocks.add(new ParsedDocument.Block(type, text, level, pageNo, start, end));
        cursor = end + 2;
    }

    void heading(String text, int level, Integer pageNo) {
        add(ParsedDocument.BlockType.HEADING, text, level, pageNo);
    }

    void paragraph(String text, Integer pageNo) {
        add(ParsedDocument.BlockType.PARAGRAPH, text, 0, pageNo);
    }

    void table(String text, Integer pageNo) {
        add(ParsedDocument.BlockType.TABLE, text, 0, pageNo);
    }

    ParsedDocument finish(int pageCount) {
        return new ParsedDocument(List.copyOf(blocks), Math.max(1, pageCount), Math.max(cursor, 0));
    }

    boolean isEmpty() {
        return blocks.isEmpty();
    }
}
