package com.wxxm.unit;

import com.wxxm.service.assistant.pii.PiiSanitizer;
import com.wxxm.service.assistant.pii.SanitizationResult;
import com.wxxm.service.assistant.pii.StructuredPii;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 出站 PII 脱敏单测（`P5 四轮` / `ADR-0077`）。
 *
 * <p>固定的四条底线：
 * <ol>
 *   <li>结构化已知值（姓名/手机号/序列号）必须被替换；</li>
 *   <li>无标签姓名/地址也要处理，但不能把"客户反馈"这类正常表述误伤；</li>
 *   <li>无法判定的长数字 → {@code cloudSafe=false}（拒绝云端，而不是猜）；</li>
 *   <li>正常维修术语必须原样保留（脱敏不能把上下文毁掉）。</li>
 * </ol>
 */
@DisplayName("P5 四轮：出站 PII 脱敏")
class PiiSanitizerTest {

    private final PiiSanitizer sanitizer = new PiiSanitizer();

    private static StructuredPii known() {
        return new StructuredPii(List.of("张伟"), List.of("13812345678"),
                List.of("SN-QA-99887766"), List.of("zhangwei@example.com"), List.of());
    }

    @Test
    @DisplayName("结构化已知值：姓名/手机号/序列号全部替换，cloudSafe=true")
    void masksStructuredValues() {
        String text = "客户张伟反馈屏幕竖线，电话 13812345678，序列号 SN-QA-99887766，请分析。";
        SanitizationResult result = sanitizer.sanitize(text, known());

        assertThat(result.cloudSafe()).isTrue();
        assertThat(result.sanitizedText()).doesNotContain("张伟")
                .doesNotContain("13812345678")
                .doesNotContain("SN-QA-99887766");
        assertThat(result.sanitizedText()).contains("屏幕竖线");
        assertThat(result.categories()).contains("NAME", "PHONE", "DEVICE_SN");
        assertThat(result.replacements()).isGreaterThanOrEqualTo(3);
        assertThat(result.strategyVersion()).isEqualTo(PiiSanitizer.STRATEGY_VERSION);
    }

    @Test
    @DisplayName("无标签姓名：'客户张伟，' 被替换；'客户反馈' 不被误伤")
    void handlesUnlabeledNameWithoutFalsePositive() {
        SanitizationResult name = sanitizer.sanitize("客户张伟，屏幕不亮。", StructuredPii.EMPTY);
        assertThat(name.sanitizedText()).doesNotContain("张伟");
        assertThat(name.sanitizedText()).contains("[客户]");

        SanitizationResult verb = sanitizer.sanitize("客户反馈屏幕不亮，需要上门。", StructuredPii.EMPTY);
        assertThat(verb.sanitizedText()).contains("客户反馈");
    }

    @Test
    @DisplayName("无标签地址：'望京西路 88 号' 被替换")
    void masksUnlabeledAddress() {
        SanitizationResult result = sanitizer.sanitize("收货地址望京西路 88 号，联系客户李雷。", StructuredPii.EMPTY);
        assertThat(result.sanitizedText()).doesNotContain("望京西路 88 号");
        assertThat(result.sanitizedText()).contains("[地址]");
        assertThat(result.categories()).contains("ADDRESS");
    }

    @Test
    @DisplayName("邮箱 / 身份证 / 银行卡 / IMEI 按类别替换")
    void masksPatternCategories() {
        String text = "邮箱 zhangwei@example.com，证件 110101199003071234，卡号 6222021234567890123，"
                + "IMEI 861234567890123。";
        SanitizationResult result = sanitizer.sanitize(text, StructuredPii.EMPTY);

        assertThat(result.sanitizedText()).doesNotContain("zhangwei@example.com")
                .doesNotContain("110101199003071234")
                .doesNotContain("6222021234567890123")
                .doesNotContain("861234567890123");
        assertThat(result.categories()).contains("EMAIL", "ID_CARD", "BANK_CARD", "DEVICE_SN");
        assertThat(result.cloudSafe()).isTrue();
    }

    @Test
    @DisplayName("历史块同样处理：旧消息里的完整 PII 不因来自数据库而放过")
    void masksHistoryBlock() {
        String history = "<对话历史>\n技师：客户张伟 13812345678 屏幕竖线，序列号 SN-QA-99887766\n"
                + "助手：建议先断电重压排线\n</对话历史>";
        SanitizationResult result = sanitizer.sanitize(history, known());

        assertThat(result.sanitizedText()).doesNotContain("13812345678")
                .doesNotContain("SN-QA-99887766")
                .doesNotContain("张伟");
        assertThat(result.cloudSafe()).isTrue();
    }

    @Test
    @DisplayName("12~14 位无法判定的长数字 → cloudSafe=false（拒绝外发，不猜）")
    void unclassifiedLongDigitsRefusesCloud() {
        SanitizationResult result = sanitizer.sanitize("会员卡号 8899001122334 抵扣维修费。", StructuredPii.EMPTY);

        assertThat(result.cloudSafe()).isFalse();
        assertThat(result.residualRisk()).isTrue();
        assertThat(result.categories()).contains("UNCLASSIFIED_ID");
    }

    @Test
    @DisplayName("干净维修文本：不替换、cloudSafe=true（避免过度脱敏）")
    void keepsMaintenanceTextIntact() {
        String text = "iPhone 13 屏幕出现彩色竖线，先断电重压排线座，再测背光供电 3.3V。";
        SanitizationResult result = sanitizer.sanitize(text, StructuredPii.EMPTY);

        assertThat(result.sanitizedText()).isEqualTo(text);
        assertThat(result.cloudSafe()).isTrue();
        assertThat(result.replacements()).isZero();
    }

    @Test
    @DisplayName("结构化值出现在更长的文本中也会被替换（同一客户跨轮重复出现）")
    void replacesEveryOccurrence() {
        String text = "张伟说屏幕坏，张伟要求今天取机，回电 13812345678（张伟本人）。";
        SanitizationResult result = sanitizer.sanitize(text, known());

        assertThat(result.sanitizedText()).doesNotContain("张伟").doesNotContain("13812345678");
        assertThat(result.replacements()).isGreaterThanOrEqualTo(3);
    }

    @Test
    @DisplayName("空文本：安全且无替换")
    void emptyTextIsSafe() {
        SanitizationResult result = sanitizer.sanitize("", known());
        assertThat(result.cloudSafe()).isTrue();
        assertThat(result.sanitizedText()).isEmpty();
    }

    @Test
    @DisplayName("带标签姓名/地址：保留标签、替换值")
    void masksLabeledFields() {
        SanitizationResult result = sanitizer.sanitize("客户：王小明；地址：北京市朝阳区建国路 88 号 3 单元 501",
                StructuredPii.EMPTY);
        assertThat(result.sanitizedText()).doesNotContain("王小明");
        assertThat(result.sanitizedText()).contains("[客户]");
        assertThat(result.sanitizedText()).doesNotContain("建国路 88 号");
    }
}
