package com.wxxm.service.knowledge.retrieval;

import java.util.ArrayList;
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
 */
public final class KnowledgeTokenizer {

    private static final Pattern ASCII_WORD = Pattern.compile("[A-Za-z0-9_]+");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4E00-\\u9FFF]+");

    private KnowledgeTokenizer() {
    }

    /**
     * 分词。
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
}
