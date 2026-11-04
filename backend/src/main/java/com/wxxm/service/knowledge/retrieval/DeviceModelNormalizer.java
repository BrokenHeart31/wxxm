package com.wxxm.service.knowledge.retrieval;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 品牌 / 型号的规范化键（`P4` 四轮，修复审测 `P1-03`）。
 *
 * <p><b>要解决的问题</b>：知识文档的 `device_model` 是导入时人工填写的自由文本，工单侧的型号来自设备档案，
 * 两者都是人写的。审测实测：同一份《小米 13 屏幕总成更换 SOP》，用户输入 `小米13`（少一个空格）
 * 就整篇消失，系统只返回通用《屏幕更换质检规范》并且 `matched=true`——技师拿到的是"看起来相关"的
 * 错误资料，而且界面没有任何提示。
 *
 * <p><b>为什么不能粗暴模糊化</b>：`iPhone 13` / `iPhone 13 Pro` / `iPhone 13 Pro Max` 是三种机器，
 * 维修手册与备件都不同。用 LIKE '%13%' 或编辑距离，会把 Pro 的手册塞给非 Pro 的机器。
 * 因此这里做的是**等价类归一化**：只抹掉"同一个型号的不同写法"，不跨越型号边界。
 *
 * <p><b>规则（确定性、可单测）</b>：
 * <ol>
 *   <li>Unicode <b>NFKC</b>：`ｉＰｈｏｎｅ　１３` → `iPhone 13`（全角→半角，兼容字符归一）；</li>
 *   <li>转小写（`Locale.ROOT`，避免土耳其语 i 问题）；</li>
 *   <li>去掉<b>所有</b>空白（含全角空格、NBSP、制表符）——中文书写里"小米 13 / 小米13"是同一个型号；</li>
 *   <li>去掉各种分隔符（`-` `－` `—` `–` `‐` `‑` `_` `／` `/`）——`iPhone-13` 与 `iPhone 13`
 *       是同一台机器，保留连字符只会制造第二套写法。</li>
 * </ol>
 *
 * <p><b>刻意不做</b>：不删括号内容、不删 `pro`/`plus`/`ultra`/`max`/`se` 等后缀、不做词干化、
 * 不做编辑距离。这些都会把不同机型并成一类。
 *
 * <p><b>为空时返回 {@code null}</b>：`null` 在检索里表示"不按该维度过滤"，
 * 与"过滤到空字符串"必须区分开。
 */
public final class DeviceModelNormalizer {

    /** 视为"书写分隔符"、不参与匹配的字符（NFKC 之后仍需处理的长音/破折号/斜杠）。 */
    private static final String SEPARATORS = "-－—–‐‑_/／";

    private DeviceModelNormalizer() {
    }

    /**
     * 规范化。
     *
     * @param raw 原始文本（可空）
     * @return 规范化键；输入为空或规范化后为空时返回 {@code null}
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String value = Normalizer.normalize(raw, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isWhitespace(ch) || Character.isSpaceChar(ch) || ch == '\u00A0') {
                continue;
            }
            if (SEPARATORS.indexOf(ch) >= 0) {
                continue;
            }
            out.append(ch);
        }
        return out.isEmpty() ? null : out.toString();
    }

    /**
     * 两个原始型号是否属于同一等价类（供测试与"同型号"判定复用）。
     *
     * @param left  左值
     * @param right 右值
     * @return 规范化后相等且都非空
     */
    public static boolean sameModel(String left, String right) {
        String a = normalize(left);
        String b = normalize(right);
        return a != null && a.equals(b);
    }
}
