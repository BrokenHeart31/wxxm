package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 调用统计集成测试（`T-P502` / `ADR-0074`）。
 *
 * <p>用 2020-01 的隔离时间窗插入夹具行，避免受其它用例/历史数据影响。
 * 断言的是**聚合口径**：本地/云端、成功率、平均与 P95、token、估算成本、降级次数。
 *
 * <p>不涉及真实云端调用：成本是"按配置价格估算"，不是账单。
 */
@DisplayName("P5 二轮：助手调用统计")
class AssistantStatsIT extends AbstractOrderItSupport {

    private static final String FROM = "2020-01-01";
    private static final String TO = "2020-01-03";

    private void insertLog(long id, long orderId, String provider, String model, int elapsedMs,
                           String result, Long costMicros, int streamed, int fallback, String day) {
        jdbc.update("""
                INSERT INTO model_call_log (id, request_id, order_id, user_id, provider, model, model_revision,
                                            purpose, model_called, retrieval_candidates, context_chunks,
                                            context_chars, citation_count, rejected_citation_count, elapsed_ms,
                                            prompt_tokens, completion_tokens, result_category, failure_category,
                                            error_brief, created_at, requested_mode, routing_mode, fallback_used,
                                            fallback_reason, cloud_authorized, provider_attempts, finish_reason,
                                            usage_estimated, estimated_cost_micros, cost_currency, price_version, streamed)
                VALUES (?, ?, ?, 1, ?, ?, 'rev-1', 'ORDER_ASSIST', 1, 6, 3, 900, 2, 0, ?,
                        120, 60, ?, NULL, NULL, ?, 'LOCAL_ONLY', 'LOCAL_ONLY', ?, ?, 0, 1, 'stop',
                        0, ?, ?, 'it-price-v1', ?)
                """, id, "it-stats-" + id, orderId, provider, model, elapsedMs, result,
                java.sql.Timestamp.valueOf(day + " 10:00:00"), fallback,
                fallback == 1 ? "LOCAL_MODEL_OFFLINE" : null, costMicros,
                costMicros == null ? null : "CNY", streamed);
    }

    @Test
    @DisplayName("管理员统计：本地/云端、成功率、P95、token、成本、降级逐项正确")
    void shouldAggregateStatsForAdmin() throws Exception {
        createUser(9_794_001L, "it_stats_admin", BRANCH_MAIN, "ADMIN");
        createUser(9_794_002L, "it_stats_tech", BRANCH_MAIN, "TECH");
        String adminToken = login("it_stats_admin");
        String techToken = login("it_stats_tech");

        long orderId = createOrder(9_795_001L, createCustomer(9_796_001L, "IT 统计客户", "13900000551"),
                createDevice(9_797_001L, 9_796_001L, "ITSN-STATS-1", null, null, null),
                BRANCH_MAIN, 10, 1, 0, 0);

        insertLog(9_798_001L, orderId, "fake", "fake-assistant", 100, "ANSWERED", null, 0, 0, "2020-01-01");
        insertLog(9_798_002L, orderId, "fake", "fake-assistant", 200, "ANSWERED", null, 0, 0, "2020-01-01");
        insertLog(9_798_003L, orderId, "fake", "fake-assistant", 300, "GENERATION_FAILED", null, 0, 0, "2020-01-01");
        insertLog(9_798_004L, orderId, "fake-cloud", "fake-cloud-model", 400, "ANSWERED", 1000L, 1, 0, "2020-01-02");
        insertLog(9_798_005L, orderId, "fake-cloud", "fake-cloud-model", 500, "ANSWERED", 3000L, 1, 1, "2020-01-02");

        mvc.perform(get("/assistant/admin/stats")
                        .param("from", FROM).param("to", TO)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalCalls").value(5))
                .andExpect(jsonPath("$.data.cloudCalls").value(2))
                .andExpect(jsonPath("$.data.successCalls").value(4))
                .andExpect(jsonPath("$.data.successRate").value(0.8))
                .andExpect(jsonPath("$.data.avgElapsedMs").value(300))
                .andExpect(jsonPath("$.data.p95ElapsedMs").value(500))
                .andExpect(jsonPath("$.data.fallbackCalls").value(1))
                .andExpect(jsonPath("$.data.streamedCalls").value(2))
                .andExpect(jsonPath("$.data.estimatedCostMicros").value(4000))
                .andExpect(jsonPath("$.data.currency").value("CNY"))
                .andExpect(jsonPath("$.data.byDay.length()").value(2))
                .andExpect(jsonPath("$.data.byDay[0].date").value("2020-01-01"))
                .andExpect(jsonPath("$.data.byDay[0].calls").value(3))
                .andExpect(jsonPath("$.data.byDay[1].cloudCalls").value(2))
                .andExpect(jsonPath("$.data.byModel.length()").value(2))
                .andExpect(jsonPath("$.data.config.mode").value("LOCAL_ONLY"))
                .andExpect(jsonPath("$.data.config.cloudConfigured").value(true))
                .andExpect(jsonPath("$.data.budget.reason").exists());

        // 非管理员：真实 403
        mvc.perform(get("/assistant/admin/stats").header("Authorization", "Bearer " + techToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("参数校验：from>to → 400；区间超过 90 天 → 400")
    void shouldValidateRange() throws Exception {
        createUser(9_794_011L, "it_stats_admin2", BRANCH_MAIN, "ADMIN");
        String adminToken = login("it_stats_admin2");

        mvc.perform(get("/assistant/admin/stats")
                        .param("from", "2020-01-05").param("to", "2020-01-01")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/assistant/admin/stats")
                        .param("from", "2020-01-01").param("to", "2020-06-01")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest());
    }
}
