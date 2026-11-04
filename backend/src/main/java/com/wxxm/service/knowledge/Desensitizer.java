package com.wxxm.service.knowledge;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 历史维修案例脱敏（`T-P401` / 设计 32 §8）。
 *
 * <p>只做**可判定的模式替换**（手机号、身份证、带标签的姓名/地址/序列号），不做"猜测式"脱敏：
 * 猜错会把技术描述改坏，猜漏会泄露隐私。因此配套一条硬规则——`doc_type=2`（案例）导入时
 * 必须显式 `desensitized=true`（操作者已人工脱敏），系统再做一次模式兜底；
 * 两者都不做就拒绝导入。
 */
@Component
public class Desensitizer {

    private static final Pattern PHONE = Pattern.compile("1[3-9]\\d{9}");
    private static final Pattern ID_CARD = Pattern.compile("\\d{17}[\\dXx]");
    private static final Pattern LABELED_NAME = Pattern.compile("(客户|姓名|联系人)[:：]\\s*[\\u4E00-\\u9FFF]{2,4}");
    private static final Pattern LABELED_ADDRESS = Pattern.compile(
            "(地址|住址)[:：]\\s*[^\\n，。;；]{4,40}?(?=\\s*(?:SN|序列号|机身号|手机|电话|故障|现象|$))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LABELED_SN = Pattern.compile("(SN|序列号|机身号)[:：]?\\s*[A-Za-z0-9-]{6,32}",
            Pattern.CASE_INSENSITIVE);

    /**
     * 模式脱敏。
     *
     * @param text 原文
     * @return 脱敏结果（含替换次数，用于日志与测试）
     */
    public Result mask(String text) {
        if (text == null || text.isEmpty()) {
            return new Result("", 0);
        }
        int[] count = {0};
        String masked = replace(text, PHONE, m -> "1**********", count);
        masked = replace(masked, ID_CARD, m -> "******************", count);
        masked = replace(masked, LABELED_NAME, m -> m.group(1) + "：***", count);
        masked = replace(masked, LABELED_ADDRESS, m -> m.group(1) + "：***", count);
        masked = replace(masked, LABELED_SN, m -> m.group(1) + "：***", count);
        return new Result(masked, count[0]);
    }

    /**
     * 检测是否仍含明显个人信息（不修改文本，供导入前校验/日志）。
     *
     * @param text 文本
     * @return 命中项数量
     */
    public int detect(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int hits = 0;
        for (Pattern pattern : List.of(PHONE, ID_CARD, LABELED_NAME, LABELED_ADDRESS, LABELED_SN)) {
            if (pattern.matcher(text).find()) {
                hits++;
            }
        }
        return hits;
    }

    private static String replace(String text, Pattern pattern, java.util.function.Function<java.util.regex.Matcher, String> replacer,
                                  int[] count) {
        java.util.regex.Matcher matcher = pattern.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        while (matcher.find()) {
            count[0]++;
            matcher.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(replacer.apply(matcher)));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /**
     * 脱敏结果。
     *
     * @param text  脱敏后文本
     * @param count 替换次数
     */
    public record Result(String text, int count) {
    }
}
