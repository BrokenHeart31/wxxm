package com.wxxm.service.knowledge.parse;

import java.util.List;

/**
 * 解析结果（`T-P401`）：保留**结构**而不是一坨文本。
 *
 * @param blocks    按原文顺序的块（标题/段落/表格）
 * @param pageCount PDF 页数；其它格式为 1
 * @param charCount 清洗后全文长度（用于校验偏移）
 */
public record ParsedDocument(List<Block> blocks, int pageCount, int charCount) {

    /** 块类型。 */
    public enum BlockType {
        /** 标题（`level` 有效，1 为最高级）。 */
        HEADING,
        /** 正文段落。 */
        PARAGRAPH,
        /** 表格（按行保留结构）。 */
        TABLE
    }

    /**
     * 结构块。
     *
     * @param type      类型
     * @param text      清洗后的文本（表格为 `|` 分隔的行）
     * @param level     标题层级（非标题为 0）
     * @param pageNo    页码（1 起；不可知为 null）
     * @param charStart 在清洗后全文中的起点
     * @param charEnd   终点（不含）
     */
    public record Block(BlockType type, String text, int level, Integer pageNo, int charStart, int charEnd) {

        public static Block heading(String text, int level, Integer pageNo, int start, int end) {
            return new Block(BlockType.HEADING, text, level, pageNo, start, end);
        }

        public static Block paragraph(String text, Integer pageNo, int start, int end) {
            return new Block(BlockType.PARAGRAPH, text, 0, pageNo, start, end);
        }

        public static Block table(String text, Integer pageNo, int start, int end) {
            return new Block(BlockType.TABLE, text, 0, pageNo, start, end);
        }
    }
}
