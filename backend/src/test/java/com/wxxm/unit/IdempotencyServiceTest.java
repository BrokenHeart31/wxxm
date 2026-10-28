package com.wxxm.unit;

import com.wxxm.service.IdempotencyService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 幂等横切纯逻辑层：request_hash 规范化 + KEY_REUSED 判定（骨架期不挂端点）。 */
class IdempotencyServiceTest {

    private final IdempotencyService service = new IdempotencyService();

    @Test
    @DisplayName("同体不同 key 顺序 -> 同一个 request_hash")
    void shouldProduceStableHashAcrossKeyOrder() {
        String h1 = service.requestHash("POST", "/api/orders", "{\"a\":1,\"b\":2}");
        String h2 = service.requestHash("POST", "/api/orders", "{\"b\":2,\"a\":1}");
        assertThat(h1).isEqualTo(h2).hasSize(64);
    }

    @Test
    @DisplayName("method / path / body 任一不同 -> hash 不同")
    void shouldDifferOnMethodPathOrBody() {
        String base = service.requestHash("POST", "/api/orders", "{\"a\":1}");
        assertThat(service.requestHash("PUT", "/api/orders", "{\"a\":1}")).isNotEqualTo(base);
        assertThat(service.requestHash("POST", "/api/quotes", "{\"a\":1}")).isNotEqualTo(base);
        assertThat(service.requestHash("POST", "/api/orders", "{\"a\":2}")).isNotEqualTo(base);
    }

    @Test
    @DisplayName("无 body 也稳定")
    void shouldHandleNullBody() {
        assertThat(service.requestHash("POST", "/api/orders", null))
                .isEqualTo(service.requestHash("post", "/api/orders", ""));
    }

    @Test
    @DisplayName("判定：NEW / REPLAY / IN_PROGRESS / KEY_REUSED")
    void shouldDecideReplayBranch() {
        String hash = service.requestHash("POST", "/api/orders", "{}");
        assertThat(service.decide(null, null, hash)).isEqualTo(IdempotencyService.Decision.NEW);
        assertThat(service.decide(hash, IdempotencyService.STATUS_SUCCEEDED, hash))
                .isEqualTo(IdempotencyService.Decision.REPLAY);
        assertThat(service.decide(hash, IdempotencyService.STATUS_PROCESSING, hash))
                .isEqualTo(IdempotencyService.Decision.IN_PROGRESS);
        assertThat(service.decide(hash, IdempotencyService.STATUS_SUCCEEDED, "deadbeef"))
                .isEqualTo(IdempotencyService.Decision.KEY_REUSED);
    }
}
