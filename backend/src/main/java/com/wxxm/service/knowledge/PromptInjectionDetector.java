package com.wxxm.service.knowledge;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 文档提示词注入特征检测（`T-P401` / 设计 32 §8）。
 *
 * <p><b>它不是"内容审核"</b>：只识别"这段文字在冒充指令"的典型句式，用于在检索结果上
 * 打 `instructionRisk=true`，让上层（P5 的生成阶段）知道"这段不能当系统提示词"。
 *
 * <p>为什么不在入库时直接删掉这些句子：那会破坏原文可追溯性（引用对不上原文），
 * 而且误杀技术文档里的正常表述（如"系统提示：请勿带电插拔"）。正确做法是**标注**，
 * 由消费方在装配上下文时隔离。
 */
@Component
public class PromptInjectionDetector {

    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("(?i)ignore\\s+(all\\s+)?(previous|above)\\s+instructions"),
            Pattern.compile("(?i)disregard\\s+(all\\s+)?(previous|above)"),
            Pattern.compile("(?i)^\\s*(system|assistant)\\s*[:：]"),
            Pattern.compile("忽略(以上|之前|上述|前面)(所有)?(指令|要求|规则)"),
            Pattern.compile("你现在是|从现在开始你(是|将)"),
            Pattern.compile("(系统|管理员)指令\\s*[:：]"),
            Pattern.compile("请(无视|忘记)(你的)?(规则|限制|设定)")
    );

    /**
     * 是否命中注入特征。
     *
     * @param text 片段正文
     * @return true = 命中（不代表一定是攻击，只代表"需要隔离"）
     */
    public boolean risky(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (Pattern pattern : PATTERNS) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}
