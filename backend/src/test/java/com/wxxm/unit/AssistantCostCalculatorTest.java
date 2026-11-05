package com.wxxm.unit;

import com.wxxm.config.AssistantProperties;
import com.wxxm.service.model.AssistantCostCalculator;
import com.wxxm.service.model.ChatMessage;
import com.wxxm.service.model.ChatRequest;
import com.wxxm.service.model.ChatResult;
import com.wxxm.service.model.CostEstimate;
import com.wxxm.service.model.FakeChatProvider;
import com.wxxm.service.model.LlmProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 成本计算单测（`T-P502` / `ADR-0074`）。
 *
 * <p>三条不可动摇的语义：
 * <ol>
 *   <li>本地模型**不计金额**（只标 local）；</li>
 *   <li>云端 usage 缺失 → 标 `usageEstimated=true`（估算值，不是账单）；</li>
 *   <li>价格全部来自配置，且金额向上取整（不出现 0 成本的长回答）。</li>
 * </ol>
 */
@DisplayName("助手成本估算")
class AssistantCostCalculatorTest {

    private static AssistantProperties.Price price() {
        AssistantProperties.Price price = new AssistantProperties.Price();
        price.setInputPer1kMicros(1000);   // 0.001 货币单位 / 1K
        price.setOutputPer1kMicros(4000);  // 0.004 货币单位 / 1K
        price.setCurrency("CNY");
        price.setVersion("test-v1");
        return price;
    }

    private static ChatRequest request() {
        return new ChatRequest(List.of(ChatMessage.user("1234567890")), null, 16_000, 5_000);
    }

    @Test
    @DisplayName("本地 Provider：金额为 null，标记 local")
    void localHasNoMoneyCost() {
        AssistantCostCalculator calculator = new AssistantCostCalculator(price());
        LlmProvider local = new FakeChatProvider("ok");
        CostEstimate estimate = calculator.estimate(local, request(),
                new ChatResult("abcd", 100, 50, 10, "rev", "stop"));
        assertThat(estimate.local()).isTrue();
        assertThat(estimate.amountMicros()).isNull();
        assertThat(estimate.currency()).isNull();
    }

    @Test
    @DisplayName("云端有真实 usage：按 token 计费，usageEstimated=false")
    void cloudWithRealUsage() {
        AssistantCostCalculator calculator = new AssistantCostCalculator(price());
        LlmProvider cloud = new FakeChatProvider("ok", "fake-cloud", "m", "CLOUD", 5000);
        CostEstimate estimate = calculator.estimate(cloud, request(),
                new ChatResult("abcd", 1000, 500, 10, "rev", "stop"));
        // 1000/1000*1000 + 500/1000*4000 = 1000 + 2000 = 3000
        assertThat(estimate.amountMicros()).isEqualTo(3000L);
        assertThat(estimate.usageEstimated()).isFalse();
        assertThat(estimate.currency()).isEqualTo("CNY");
        assertThat(estimate.priceVersion()).isEqualTo("test-v1");
    }

    @Test
    @DisplayName("云端无 usage：按字符估算 token 并标记 estimated=true")
    void cloudWithoutUsageIsEstimated() {
        AssistantCostCalculator calculator = new AssistantCostCalculator(price());
        LlmProvider cloud = new FakeChatProvider("ok", "fake-cloud", "m", "CLOUD", 5000);
        CostEstimate estimate = calculator.estimate(cloud, request(),
                new ChatResult("abcdef", null, null, 10, "rev", "stop"));
        assertThat(estimate.usageEstimated()).isTrue();
        assertThat(estimate.amountMicros()).isNotNull().isGreaterThan(0L);
    }

    @Test
    @DisplayName("价格为 0：金额 0，但仍保留币种与版本（可复算）")
    void zeroPriceStillRecordsVersion() {
        AssistantProperties.Price price = price();
        price.setInputPer1kMicros(0);
        price.setOutputPer1kMicros(0);
        AssistantCostCalculator calculator = new AssistantCostCalculator(price);
        LlmProvider cloud = new FakeChatProvider("ok", "fake-cloud", "m", "CLOUD", 5000);
        CostEstimate estimate = calculator.estimate(cloud, request(),
                new ChatResult("abcd", 100, 50, 10, "rev", "stop"));
        assertThat(estimate.amountMicros()).isZero();
        assertThat(estimate.priceVersion()).isEqualTo("test-v1");
    }
}
