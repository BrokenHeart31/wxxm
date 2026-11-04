package com.wxxm.service.knowledge.retrieval;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 中英文混合分词（`T-P403`）：**同时服务于 BM25 与特征哈希向量**。
 *
 * <p>中文没有空格，又不想引入词典分词（会带进一个需要维护的依赖）。这里用
 * **字 + 二元组**：`屏幕闪烁` → `屏幕`/`幕闪`/`闪烁`（二元组）+ 单字兜底。
 * 二元组对"故障码 E3""型号 A2337"这类短词足够，且无需领域词典；代价是召回偏字面，
 * 同义词（花屏/显示异常）需要 embedding 通道补——这正是双路召回存在的理由。
 *
 * <p><b>P4 四轮新增 {@link #keyCount}/{@link #forEachKey}</b>：检索要对**全部**候选块做 BM25
 * （审测 `P1-01` 的修复要求），如果每个词元都 `substring` 出一个 String，5 万块 × 600 字
 * 就是 3000 万个短命对象——实测每次检索分配 190 MiB，GC 压力远大于计算本身。
 * 因此热路径改成"边扫边算 64 位词元键"，零对象分配；`tokenize()` 保留给特征哈希向量
 * （那里需要字符串本身），语义与键版本完全一致。
 */
public final class KnowledgeTokenizer {

    private static final Pattern ASCII_WORD = Pattern.compile("[A-Za-z0-9_]+");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4E00-\\u9FFF]+");

    /** FNV-1a 64 位偏移基。 */
    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    /** FNV-1a 64 位质数。 */
    private static final long FNV_PRIME = 0x100000001b3L;

    private KnowledgeTokenizer() {
    }

    /** 词元消费者（避免装箱）。 */
    @FunctionalInterface
    public interface KeyConsumer {
        /**
         * 接收一个词元。
         *
         * @param key 词元键
         */
        void accept(long key);
    }

    /**
     * 分词（字符串版，语义与 {@link #forEachKey} 一致）。
     *
     * @param text 文本（可空）
     * @return 词元列表（可能为空）
     */
    public static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return tokens;
        }
        Matcher words = ASCII_WORD.matcher(text);
        while (words.find()) {
            tokens.add(words.group().toLowerCase(Locale.ROOT));
        }
        Matcher runs = CJK_RUN.matcher(text);
        while (runs.find()) {
            String run = runs.group();
            if (run.length() == 1) {
                tokens.add(run);
                continue;
            }
            for (int i = 0; i + 1 < run.length(); i++) {
                tokens.add(run.substring(i, i + 2));
            }
        }
        return tokens;
    }

    /**
     * 去重词元（用于向量特征，避免同一二元组在长文里重复计权）。
     *
     * @param text 文本
     * @return 去重后的词元
     */
    public static List<String> distinctTokens(String text) {
        return tokenize(text).stream().distinct().toList();
    }

    /**
     * 统计词元个数（与 {@link #forEachKey} 的调用次数一致）。
     *
     * @param text 文本（可空）
     * @return 词元数
     */
    public static int keyCount(CharSequence text) {
        if (text == null || text.length() == 0) {
            return 0;
        }
        int count = 0;
        int i = 0;
        int n = text.length();
        while (i < n) {
            char ch = text.charAt(i);
            if (isAsciiWord(ch)) {
                count++;
                while (i < n && isAsciiWord(text.charAt(i))) {
                    i++;
                }
            } else if (isCjk(ch)) {
                int start = i;
                while (i < n && isCjk(text.charAt(i))) {
                    i++;
                }
                int length = i - start;
                count += length == 1 ? 1 : length - 1;
            } else {
                i++;
            }
        }
        return count;
    }

    /**
     * 逐词元回调（零分配热路径）。
     *
     * <p>规则与 {@link #tokenize} 完全一致：ASCII 连续串算一个词元（转小写），
     * 中文连续串按二元组切分，长度为 1 的中文串按单字。
     *
     * @param text     文本（可空）
     * @param consumer 消费者
     * @return 回调次数（词元数）
     */
    public static int forEachKey(CharSequence text, KeyConsumer consumer) {
        if (text == null || text.length() == 0) {
            return 0;
        }
        int count = 0;
        int i = 0;
        int n = text.length();
        while (i < n) {
            char ch = text.charAt(i);
            if (isAsciiWord(ch)) {
                long hash = FNV_OFFSET;
                while (i < n && isAsciiWord(text.charAt(i))) {
                    char c = text.charAt(i);
                    if (c >= 'A' && c <= 'Z') {
                        c = (char) (c + 32);
                    }
                    hash = (hash ^ c) * FNV_PRIME;
                    i++;
                }
                consumer.accept(hash);
                count++;
            } else if (isCjk(ch)) {
                int start = i;
                while (i < n && isCjk(text.charAt(i))) {
                    i++;
                }
                int length = i - start;
                if (length == 1) {
                    consumer.accept(fnv(text, start, 1));
                    count++;
                } else {
                    for (int k = 0; k + 1 < length; k++) {
                        consumer.accept(fnv(text, start + k, 2));
                        count++;
                    }
                }
            } else {
                i++;
            }
        }
        return count;
    }

    /**
     * 查询词的去重键集合（供 BM25 逐块统计词频用）。
     *
     * @param text 查询
     * @return 去重后的键（保持首次出现顺序）
     */
    public static long[] distinctKeys(String text) {
        if (text == null || text.isEmpty()) {
            return new long[0];
        }
        long[] buffer = new long[Math.max(16, keyCount(text))];
        int size = 0;
        int n = text.length();
        int i = 0;
        while (i < n) {
            char ch = text.charAt(i);
            long key;
            if (isAsciiWord(ch)) {
                long hash = FNV_OFFSET;
                while (i < n && isAsciiWord(text.charAt(i))) {
                    char c = text.charAt(i);
                    if (c >= 'A' && c <= 'Z') {
                        c = (char) (c + 32);
                    }
                    hash = (hash ^ c) * FNV_PRIME;
                    i++;
                }
                key = hash;
            } else if (isCjk(ch)) {
                int start = i;
                while (i < n && isCjk(text.charAt(i))) {
                    i++;
                }
                int length = i - start;
                if (length == 1) {
                    key = fnv(text, start, 1);
                } else {
                    // 一个中文串会产生多个二元组，逐个处理
                    for (int k = 0; k + 1 < length; k++) {
                        long kk = fnv(text, start + k, 2);
                        if (!contains(buffer, size, kk)) {
                            buffer = grow(buffer, size);
                            buffer[size++] = kk;
                        }
                    }
                    continue;
                }
            } else {
                i++;
                continue;
            }
            if (!contains(buffer, size, key)) {
                buffer = grow(buffer, size);
                buffer[size++] = key;
            }
        }
        return Arrays.copyOf(buffer, size);
    }

    private static boolean contains(long[] buffer, int size, long key) {
        for (int i = 0; i < size; i++) {
            if (buffer[i] == key) {
                return true;
            }
        }
        return false;
    }

    private static long[] grow(long[] buffer, int size) {
        return size < buffer.length ? buffer : Arrays.copyOf(buffer, buffer.length * 2);
    }

    private static long fnv(CharSequence text, int start, int length) {
        long hash = FNV_OFFSET;
        for (int i = 0; i < length; i++) {
            hash = (hash ^ text.charAt(start + i)) * FNV_PRIME;
        }
        return hash;
    }

    private static boolean isAsciiWord(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9') || ch == '_';
    }

    private static boolean isCjk(char ch) {
        return ch >= 0x4E00 && ch <= 0x9FFF;
    }
}
