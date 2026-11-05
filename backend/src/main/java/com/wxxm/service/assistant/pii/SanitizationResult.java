package com.wxxm.service.assistant.pii;

import java.util.Set;

/**
 * 出站脱敏结果（`P5 四轮` / `ADR-0077`）。
 *
 * <p><b>唯一契约</b>：{@link #sanitizedText()} **就是**最终发送给云端的那份文本，
 * 路由决策消费的也是它。禁止"用 A 文本判断、发送 B 文本"。
 *
 * <p><b>cloudSafe=false 的含义</b>：不是"还能再努一把"，而是**拒绝云端**。
 * 调用方必须据此阻断云端出站，而不是继续发送。
 *
 * @param sanitizedText  脱敏后的文本（出站唯一来源）
 * @param cloudSafe      是否可安全发送云端（false = 必须拒绝云端）
 * @param categories     命中的敏感类别（闭集，见 {@link PiiCategory}）
 * @param residualRisk   是否存在无法可靠处理、因而拒绝外发的内容
 * @param replacements   实际替换次数（用于日志与测试，不含具体值）
 * @param strategyVersion 脱敏策略版本（落库用于复算）
 */
public record SanitizationResult(String sanitizedText, boolean cloudSafe, Set<String> categories,
                                 boolean residualRisk, int replacements, String strategyVersion) {

    public SanitizationResult {
        sanitizedText = sanitizedText == null ? "" : sanitizedText;
        categories = categories == null ? Set.of() : Set.copyOf(categories);
    }

    /** 空文本（例如知识段为空）——安全且无替换。 */
    public static SanitizationResult empty(String version) {
        return new SanitizationResult("", true, Set.of(), false, 0, version);
    }

    /** 命中类别是否包含指定项。 */
    public boolean has(String category) {
        return categories.contains(category);
    }

    /** 落库用：类别逗号串（只记类别，不记值）。 */
    public String categoriesCsv() {
        return categories.isEmpty() ? null : String.join(",", categories);
    }
}
