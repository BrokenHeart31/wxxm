package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.wxxm.mapper.ModelCallLogMapper;
import com.wxxm.service.model.LlmProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 重试成本与统计口径集成测试（`P5 四轮`）。
 *
 * <p>两条审测结论在这里被固定：
 * <ul>
 *   <li><b>P2-2</b>：结构化重试的每次真实调用都要单独落行（含 usage/成本），
 *       不能只记最后一次；</li>
 *   <li><b>P2-1</b>：P95 必须用最近秩法（第 ceil(0.95×n) 个），
 *       旧写法 `rn >= ceil(...)` 恒等于最大值。</li>
 * </ul>
 */
@DisplayName("P5 四轮：重试成本与 P95 口径")
class AssistantCostAndP95IT extends AbstractOrderItSupport {

    @Autowired
    private LlmProvider localProvider;
    @Autowired
    private ModelCallLogMapper callLogMapper;

    @AfterEach
    void reset() {
        ((com.wxxm.service.model.FakeChatProvider) localProvider).setMode("ok");
    }

    @Test
    @DisplayName("结构化重试：两次真实调用各落一行（attempt_no / parent_request_id 可追溯）")
    void logsEveryProviderAttempt() throws Exception {
        createUser(9_788_001L, "it_retry_tech", BRANCH_MAIN, "TECH");
        createUser(9_788_002L, "it_retry_mgr", BRANCH_MAIN, "MGR");
        String tech = login("it_retry_tech");
        String manager = login("it_retry_mgr");
        long orderId = retryFixture();
        importManual(manager);

        ((com.wxxm.service.model.FakeChatProvider) localProvider).setMode("bad-json");
        long cid = conversation(tech, orderId);
        mvc.perform(post("/assistant/conversations/" + cid + "/messages")
                        .contentType("application/json")
                        .content("{\"question\":\"屏幕出现彩色竖线时，先断电重压排线座吗\",\"mode\":\"LOCAL_ONLY\"}")
                        .header("Authorization", "Bearer " + tech))
                .andReturn();

        List<java.util.Map<String, Object>> rows = jdbc.queryForList(
                "SELECT attempt_no, parent_request_id, request_id, model_called, failure_category, "
                        + "result_category FROM model_call_log WHERE order_id = ? ORDER BY attempt_no", orderId);
        assertThat(rows).as("两次真实调用必须各有一行").hasSize(2);
        assertThat(rows.get(0).get("attempt_no")).isEqualTo(1);
        assertThat(rows.get(1).get("attempt_no")).isEqualTo(2);
        assertThat(rows.get(0).get("parent_request_id"))
                .as("两次尝试共享同一父请求")
                .isEqualTo(rows.get(1).get("parent_request_id"));
        assertThat(rows.get(0).get("failure_category")).isEqualTo("STRUCTURE_INVALID");
        assertThat(rows.get(0).get("model_called")).isEqualTo(1);
        assertThat(rows.get(1).get("result_category")).isEqualTo("GENERATION_FAILED");
    }

    @Test
    @DisplayName("P95：最近秩法取第 ceil(0.95n) 个，不再等于最大值")
    void p95UsesNearestRank() {
        LocalDateTime base = LocalDateTime.of(2000, 1, 1, 0, 0, 0);
        for (int i = 1; i <= 20; i++) {
            jdbc.update("""
                    INSERT INTO model_call_log (request_id, order_id, provider, model, purpose, model_called,
                                                elapsed_ms, result_category, created_at)
                    VALUES (?, 9799001, 'it-p95', 'stub', 'ORDER_ASSIST', 1, ?, 'ANSWERED', ?)
                    """, "p95-" + i, i * 10L, Timestamp.valueOf(base.plusSeconds(i)));
        }

        Long p95 = callLogMapper.p95ElapsedMs(base, base.plusDays(1));
        Long max = jdbc.queryForObject(
                "SELECT MAX(elapsed_ms) FROM model_call_log WHERE created_at >= ? AND created_at < ?",
                Long.class, base, base.plusDays(1));

        assertThat(max).isEqualTo(200L);
        // n=20 → ceil(0.95*20)=19 → 第 19 个 = 190ms（旧实现会返回 200）
        assertThat(p95).isEqualTo(190L);
    }

    @Test
    @DisplayName("统计端点：返回 P95 样本量与可信标记，且不泄露内容")
    void statsExposeSampleSizeAndReliability() throws Exception {
        createUser(9_788_011L, "it_stats_admin", BRANCH_MAIN, "ADMIN");
        String admin = login("it_stats_admin");
        MvcResult result = mvc.perform(get("/assistant/admin/stats").header("Authorization", "Bearer " + admin))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("p95SampleSize").contains("p95Reliable");
        assertThat((Integer) JsonPath.read(body, "$.data.p95SampleSize")).isNotNull();
        // 统计只出数字：不应出现 prompt / 客户信息
        assertThat(body).doesNotContain("13812345678").doesNotContain("prompt\":\"");
    }

    private long retryFixture() {
        long customerId = createCustomer(9_789_011L, "IT 重试客户", "13900000771");
        long deviceId = createDevice(9_789_012L, customerId, "ITSN-RETRY-1", null, null, null);
        long orderId = createOrder(9_789_013L, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);
        jdbc.update("UPDATE repair_order SET fault_desc = '屏幕出现彩色竖线' WHERE id = ?", orderId);
        return orderId;
    }

    private void importManual(String managerToken) throws Exception {
        String manual = """
                # ITBRAND ITMODEL 重试手册
                ## 显示异常
                屏幕出现彩色竖线时，先断电重压排线座；仍存在则更换屏幕总成。
                """;
        MvcResult result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .multipart("/knowledge/documents")
                        .file(new org.springframework.mock.web.MockMultipartFile("file", "it-retry-manual.md",
                                "text/markdown", manual.getBytes(StandardCharsets.UTF_8)))
                        .param("title", "IT 重试手册")
                        .param("docType", "1")
                        .param("source", "IT 样本（自制）")
                        .param("docVersion", "v1")
                        .param("brand", "ITBRAND")
                        .param("deviceModel", "ITMODEL")
                        .header("Authorization", "Bearer " + managerToken))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    private long conversation(String token, long orderId) throws Exception {
        MvcResult result = mvc.perform(post("/assistant/orders/" + orderId + "/conversations")
                        .contentType("application/json").content("{}")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.id")).longValue();
    }
}
