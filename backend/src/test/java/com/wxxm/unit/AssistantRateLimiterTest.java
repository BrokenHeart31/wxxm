package com.wxxm.unit;

import com.wxxm.config.AssistantProperties;
import com.wxxm.service.assistant.AssistantRateLimiter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 频率限制单测（`T-P502` / `ADR-0074`）。 */
@DisplayName("助手频率限制")
class AssistantRateLimiterTest {

    @Test
    @DisplayName("超过每用户每分钟上限 → 拒绝并给出重试秒数")
    void rejectsAfterLimit() {
        AssistantProperties properties = new AssistantProperties();
        properties.getLimits().setPerUserPerMinute(2);
        AssistantRateLimiter limiter = new AssistantRateLimiter(properties);

        assertThat(limiter.acquire(1L).allowed()).isTrue();
        assertThat(limiter.acquire(1L).allowed()).isTrue();
        AssistantRateLimiter.Result third = limiter.acquire(1L);
        assertThat(third.allowed()).isFalse();
        assertThat(third.retryAfterSeconds()).isBetween(1L, 60L);
        // 另一个用户不受影响
        assertThat(limiter.acquire(2L).allowed()).isTrue();
    }

    @Test
    @DisplayName("上限 <= 0 表示关闭限流")
    void zeroDisables() {
        AssistantProperties properties = new AssistantProperties();
        properties.getLimits().setPerUserPerMinute(0);
        AssistantRateLimiter limiter = new AssistantRateLimiter(properties);
        for (int i = 0; i < 50; i++) {
            assertThat(limiter.acquire(1L).allowed()).isTrue();
        }
    }
}
