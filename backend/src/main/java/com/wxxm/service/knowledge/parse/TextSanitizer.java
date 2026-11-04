package com.wxxm.service.knowledge.parse;

import java.util.regex.Pattern;

/**
 * 文本清洗与标题识别（`T-P401` / `T-P402`）。
 *
 * <p>清洗目标不是"好看"，而是**让分块可预测**：统一换行、去控制字符、压掉连续空行、
 * 去掉行尾空白。不做繁简转换、不做同义词替换（那会改变原文，破坏可追溯性）。
 *
 * <p>标题识别用**闭集正则**，不猜"看起来像标题"的短行：
 * `第X章/节`、`1.2.3 标题`、`一、`、`（一）`。纯数字行（如 PDF 页码 `12`）**不是标题**，
 * 直接并入正文——这正是"噪声标题率"的来源（设计 04 §2.1）。
 */
public final class TextSanitizer {

    private static final Pattern CHAPTER = Pattern.compile("^第[一二三四五六七八九十百千0-9]+[章节篇部]");
    private static final Pattern NUMBERED = Pattern.compile("^\\d{1,2}(\\.\\d{1,2}){0,3}[\\s、.．]+\\S");
    private static final Pattern CHINESE_LEVEL1 = Pattern.compile("^[一二三四五六七八九十]+、\\S");
    private static final Pattern CHINESE_LEVEL2 = Pattern.compile("^（[一二三四五六七八九十]+）\\S");
    private static final Pattern PURE_NUMBER = Pattern.compile("^\\d{1,3}$");

    private TextSanitizer() {
    }

    /**
     * 清洗一段文本。
     *
     * @param raw 原始文本（可含 CRLF / 控制字符）
     * @return 清洗后的文本（可能为空串）
     */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\n' || ch == '\t') {
                out.append(ch);
            } else if (ch < 0x20 || ch == 0x7F) {
                // 控制字符会让分块偏移与展示错位；直接丢弃
                continue;
            } else if (ch == '\u00A0') {
                out.append(' ');
            } else {
                out.append(ch);
            }
        }
        String[] lines = out.toString().split("\n", -1);
        StringBuilder normalized = new StringBuilder(out.length());
        int blankRun = 0;
        for (String line : lines) {
            String trimmed = line.replaceAll("[ \\t]+$", "");
            if (trimmed.isBlank()) {
                blankRun++;
                if (blankRun > 1) {
                    continue;
                }
                normalized.append('\n');
            } else {
                blankRun = 0;
                normalized.append(trimmed).append('\n');
            }
        }
        return normalized.toString().trim();
    }

    /**
     * 是否是标题行。
     *
     * @param line 单行（已 trim）
     * @return true = 标题
     */
    public static boolean isHeading(String line) {
        return headingLevel(line) > 0;
    }

    /**
     * 标题层级（0 = 不是标题）。
     *
     * @param line 单行
     * @return 1~3，或 0
     */
    public static int headingLevel(String line) {
        if (line == null) {
            return 0;
        }
        String text = line.trim();
        if (text.isEmpty() || text.length() > 60 || PURE_NUMBER.matcher(text).matches()) {
            return 0;
        }
        // 以句末标点结尾的是**正文/列表项**，不是标题（"1. 断开电池。"曾被误判成标题）
        char last = text.charAt(text.length() - 1);
        if (last == '。' || last == '！' || last == '？' || last == '；' || last == '，') {
            return 0;
        }
        if (CHAPTER.matcher(text).find()) {
            return 1;
        }
        if (CHINESE_LEVEL2.matcher(text).find()) {
            return 3;
        }
        if (CHINESE_LEVEL1.matcher(text).find()) {
            return 2;
        }
        if (NUMBERED.matcher(text).find()) {
            // 1. / 1.2 / 1.2.3 → 层级按点数
            int dots = 0;
            for (int i = 0; i < text.length() && (Character.isDigit(text.charAt(i)) || text.charAt(i) == '.'); i++) {
                if (text.charAt(i) == '.') {
                    dots++;
                }
            }
            return Math.min(3, Math.max(1, dots));
        }
        return 0;
    }

    /**
     * 估算 token 数（中文按字符、英文按词）。
     *
     * <p>只用于"分块大小是否合理"的判断与展示，**不用于计费**；真实 token 数由模型侧决定。
     *
     * @param text 文本
     * @return 估算值（>=1）
     */
    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int asciiWords = 0;
        boolean inWord = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) {
                cjk++;
                inWord = false;
            } else if (Character.isLetterOrDigit(ch)) {
                if (!inWord) {
                    asciiWords++;
                    inWord = true;
                }
            } else {
                inWord = false;
            }
        }
        return Math.max(1, cjk + (int) Math.ceil(asciiWords * 1.3));
    }
}
