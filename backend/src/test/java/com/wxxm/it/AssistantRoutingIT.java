package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.wxxm.config.AssistantProperties;
import com.wxxm.service.model.AssistantProviderRegistry;
import com.wxxm.service.model.FakeChatProvider;
import com.wxxm.service.model.LlmProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 路由与降级集成测试（`T-P502` / `ADR-0074`）。
 *
 * <p>云端用 `fake-cloud` 装配：**这些用例证明的是路由/授权/预算/降级的真实行为，
 * 不是"云端真实调用成功"**（本机无云端凭据，报告里如实标注）。
 *
 * <p>运行时修改 `AssistantProperties` 是为了在一个 Spring 上下文里覆盖多组配置；
 * 每个用例结束都复位，避免状态泄漏到其它 IT。
 */
@DisplayName("P5 二轮：模型路由与降级授权")
class AssistantRoutingIT extends AbstractOrderItSupport {

    @Autowired
    private AssistantProperties properties;
    @Autowired
    private AssistantProviderRegistry registry;
    @Autowired
    private LlmProvider llmProvider;

    private static final String MANUAL = """
            # ITBRAND ITMODEL 屏幕维修手册（路由）
            ## 显示异常
            屏幕出现彩色竖线时，先断电重压排线座；仍存在则更换屏幕总成。
            """;

    @AfterEach
    void resetConfig() {
        properties.getProvider().getCloud().setEnabled(false);
        properties.getRouting().setAllowedModes(List.of("LOCAL_ONLY"));
        properties.getRouting().setAllowCloudFallback(false);
        properties.getRouting().setAutoCloudContextChars(0);
        properties.getLimits().setDailyCloudBudgetMicros(5_000_000);
        properties.getLimits().setMonthlyCloudBudgetMicros(50_000_000);
        ((FakeChatProvider) llmProvider).setMode("ok");
        ((FakeChatProvider) registry.cloud()).setMode("ok");
    }

    private void enableCloud(boolean fallback) {
        properties.getProvider().getCloud().setEnabled(true);
        properties.getRouting().setAllowedModes(List.of("LOCAL_ONLY", "CLOUD_ONLY", "AUTO"));
        properties.getRouting().setAllowCloudFallback(fallback);
    }

    private void importManual(String managerToken) throws Exception {
        MvcResult result = mvc.perform(multipart("/knowledge/documents")
                        .file(new MockMultipartFile("file", "it-route-manual.md", "text/markdown",
                                MANUAL.getBytes(StandardCharsets.UTF_8)))
                        .param("title", "IT 路由测试手册")
                        .param("docType", "1")
                        .param("source", "IT 样本（自制）")
                        .param("docVersion", "v1")
                        .param("brand", "ITBRAND")
                        .param("deviceModel", "ITMODEL")
                        .header("Authorization", "Bearer " + managerToken))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    private long fixtureOrder() {
        long customerId = createCustomer(9_791_001L, "IT 路由客户", "13900000441");
        long deviceId = createDevice(9_792_001L, customerId, "ITSN-ROUTE-1", null, null, null);
        long orderId = createOrder(9_793_001L, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);
        jdbc.update("UPDATE repair_order SET fault_desc = '屏幕出现彩色竖线' WHERE id = ?", orderId);
        return orderId;
    }

    private MvcResult analyze(String token, long orderId, String mode) throws Exception {
        String body = mode == null ? "{}" : "{\"mode\":\"" + mode + "\"}";
        return mvc.perform(post("/assistant/orders/" + orderId + "/analyze")
                        .contentType("application/json").content(body)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private static int codeOf(MvcResult result) {
        try {
            return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.code");
        } catch (Exception ex) {
            return -1;
        }
    }

    @Test
    @DisplayName("LOCAL_ONLY（默认）：provider=本地 fake，不访问云端")
    void localOnlyUsesLocalProvider() throws Exception {
        createUser(9_790_101L, "it_route_mgr", BRANCH_MAIN, "MGR");
        createUser(9_790_102L, "it_route_tech", BRANCH_MAIN, "TECH");
        String managerToken = login("it_route_mgr");
        String techToken = login("it_route_tech");
        importManual(managerToken);
        long orderId = fixtureOrder();

        MvcResult result = analyze(techToken, orderId, null);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(codeOf(result)).isZero();
        assertThat((String) JsonPath.read(body, "$.data.generation.provider")).isEqualTo("fake");
        assertThat((String) JsonPath.read(body, "$.data.generation.routingMode")).isEqualTo("LOCAL_ONLY");
        assertThat((Boolean) JsonPath.read(body, "$.data.generation.cloudAuthorized")).isFalse();
        assertThat((Boolean) JsonPath.read(body, "$.data.generation.fallbackUsed")).isFalse();
    }

    @Test
    @DisplayName("CLOUD_ONLY 未授权 → 503 + 4703，且不偷偷回落本地")
    void cloudOnlyWithoutAuthorization() throws Exception {
        properties.getRouting().setAllowedModes(List.of("LOCAL_ONLY", "CLOUD_ONLY"));
        createUser(9_790_111L, "it_route_mgr2", BRANCH_MAIN, "MGR");
        createUser(9_790_112L, "it_route_tech2", BRANCH_MAIN, "TECH");
        String managerToken = login("it_route_mgr2");
        String techToken = login("it_route_tech2");
        importManual(managerToken);
        long orderId = fixtureOrder();

        MvcResult result = analyze(techToken, orderId, "CLOUD_ONLY");
        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(codeOf(result)).isEqualTo(4703);
        // 审计行仍然存在（拒绝也是业务结果）
        Long rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM model_call_log WHERE order_id = ? AND failure_category = 'CLOUD_UNAVAILABLE'",
                Long.class, orderId);
        assertThat(rows).isEqualTo(1L);
    }

    @Test
    @DisplayName("CLOUD_ONLY 已授权 → provider=fake-cloud、cloudAuthorized=true、有估算成本")
    void cloudOnlyWithAuthorization() throws Exception {
        enableCloud(false);
        createUser(9_790_121L, "it_route_mgr3", BRANCH_MAIN, "MGR");
        createUser(9_790_122L, "it_route_tech3", BRANCH_MAIN, "TECH");
        String managerToken = login("it_route_mgr3");
        String techToken = login("it_route_tech3");
        importManual(managerToken);
        long orderId = fixtureOrder();

        MvcResult result = analyze(techToken, orderId, "CLOUD_ONLY");
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(codeOf(result)).isZero();
        assertThat((String) JsonPath.read(body, "$.data.generation.provider")).isEqualTo("fake-cloud");
        assertThat((String) JsonPath.read(body, "$.data.generation.model")).isEqualTo("fake-cloud-model");
        assertThat((String) JsonPath.read(body, "$.data.generation.requestedMode")).isEqualTo("CLOUD_ONLY");
        assertThat((Boolean) JsonPath.read(body, "$.data.generation.cloudAuthorized")).isTrue();
        assertThat((Boolean) JsonPath.read(body, "$.data.generation.usageEstimated")).isFalse();
        Number cost = JsonPath.read(body, "$.data.generation.estimatedCostMicros");
        assertThat(cost.longValue()).isPositive();

        String requestId = JsonPath.read(body, "$.data.generation.requestId");
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT provider, requested_mode, routing_mode, cloud_authorized, fallback_used, " +
                        "estimated_cost_micros, cost_currency, price_version FROM model_call_log WHERE request_id = ?",
                requestId);
        assertThat(row.get("provider")).isEqualTo("fake-cloud");
        assertThat(row.get("requested_mode")).isEqualTo("CLOUD_ONLY");
        assertThat(row.get("cloud_authorized")).isEqualTo(1);
        assertThat(row.get("fallback_used")).isEqualTo(0);
        assertThat(row.get("cost_currency")).isEqualTo("CNY");
        assertThat(row.get("price_version")).isEqualTo("it-price-v1");
    }

    @Test
    @DisplayName("AUTO + 允许降级 + 本地离线 → 云端接管，fallback 原因 LOCAL_MODEL_OFFLINE")
    void autoFallsBackToCloudWhenAllowed() throws Exception {
        enableCloud(true);
        ((FakeChatProvider) llmProvider).setMode("offline");
        createUser(9_790_131L, "it_route_mgr4", BRANCH_MAIN, "MGR");
        createUser(9_790_132L, "it_route_tech4", BRANCH_MAIN, "TECH");
        String managerToken = login("it_route_mgr4");
        String techToken = login("it_route_tech4");
        importManual(managerToken);
        long orderId = fixtureOrder();

        MvcResult result = analyze(techToken, orderId, "AUTO");
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(codeOf(result)).isZero();
        assertThat((String) JsonPath.read(body, "$.data.generation.provider")).isEqualTo("fake-cloud");
        assertThat((Boolean) JsonPath.read(body, "$.data.generation.fallbackUsed")).isTrue();
        assertThat((String) JsonPath.read(body, "$.data.generation.fallbackReason"))
                .isEqualTo("LOCAL_MODEL_OFFLINE");
        assertThat((Integer) JsonPath.read(body, "$.data.generation.providerAttempts")).isEqualTo(2);
    }

    @Test
    @DisplayName("AUTO + 未开降级 + 本地离线 → 503 + 4701，零云端调用")
    void autoDoesNotFallbackWhenDisabled() throws Exception {
        enableCloud(false);
        ((FakeChatProvider) llmProvider).setMode("offline");
        createUser(9_790_141L, "it_route_mgr5", BRANCH_MAIN, "MGR");
        createUser(9_790_142L, "it_route_tech5", BRANCH_MAIN, "TECH");
        String managerToken = login("it_route_mgr5");
        String techToken = login("it_route_tech5");
        importManual(managerToken);
        long orderId = fixtureOrder();

        MvcResult result = analyze(techToken, orderId, "AUTO");
        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(codeOf(result)).isEqualTo(4701);
        Long cloudRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM model_call_log WHERE order_id = ? AND provider = 'fake-cloud'",
                Long.class, orderId);
        assertThat(cloudRows).isZero();
    }

    @Test
    @DisplayName("云端预算为 0 + CLOUD_ONLY → 200 + 4704（业务拒绝，不是 503）")
    void budgetZeroRejectsCloudOnly() throws Exception {
        enableCloud(false);
        properties.getLimits().setDailyCloudBudgetMicros(0);
        properties.getLimits().setMonthlyCloudBudgetMicros(0);
        createUser(9_790_151L, "it_route_mgr6", BRANCH_MAIN, "MGR");
        createUser(9_790_152L, "it_route_tech6", BRANCH_MAIN, "TECH");
        String managerToken = login("it_route_mgr6");
        String techToken = login("it_route_tech6");
        importManual(managerToken);
        long orderId = fixtureOrder();

        MvcResult result = analyze(techToken, orderId, "CLOUD_ONLY");
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(codeOf(result)).isEqualTo(4704);
        assertThat((String) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.budgetReason")).isEqualTo("BUDGET_ZERO");
    }

    @Test
    @DisplayName("预算为 0 + AUTO + 开降级 → 用本地，不产生云端调用")
    void budgetZeroFallsBackToLocalInAuto() throws Exception {
        enableCloud(true);
        properties.getLimits().setDailyCloudBudgetMicros(0);
        properties.getLimits().setMonthlyCloudBudgetMicros(0);
        createUser(9_790_161L, "it_route_mgr7", BRANCH_MAIN, "MGR");
        createUser(9_790_162L, "it_route_tech7", BRANCH_MAIN, "TECH");
        String managerToken = login("it_route_mgr7");
        String techToken = login("it_route_tech7");
        importManual(managerToken);
        long orderId = fixtureOrder();

        MvcResult result = analyze(techToken, orderId, "AUTO");
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(codeOf(result)).isZero();
        assertThat((String) JsonPath.read(body, "$.data.generation.provider")).isEqualTo("fake");
        assertThat((Boolean) JsonPath.read(body, "$.data.generation.fallbackUsed")).isFalse();
    }

    @Test
    @DisplayName("双模型都不可用 → 503，最终失败类别如实记录")
    void bothProvidersOffline() throws Exception {
        enableCloud(true);
        ((FakeChatProvider) llmProvider).setMode("offline");
        ((FakeChatProvider) registry.cloud()).setMode("offline");
        createUser(9_790_171L, "it_route_mgr8", BRANCH_MAIN, "MGR");
        createUser(9_790_172L, "it_route_tech8", BRANCH_MAIN, "TECH");
        String managerToken = login("it_route_mgr8");
        String techToken = login("it_route_tech8");
        importManual(managerToken);
        long orderId = fixtureOrder();

        MvcResult result = analyze(techToken, orderId, "AUTO");
        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(codeOf(result)).isEqualTo(4701);
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT provider, fallback_used, failure_category, provider_attempts FROM model_call_log " +
                        "WHERE order_id = ? ORDER BY id DESC LIMIT 1", orderId);
        assertThat(row.get("provider")).isEqualTo("fake-cloud");
        assertThat(row.get("fallback_used")).isEqualTo(1);
        assertThat(row.get("failure_category")).isEqualTo("MODEL_OFFLINE");
        assertThat(row.get("provider_attempts")).isEqualTo(2);
    }

    @Test
    @DisplayName("请求未开放的模式 → 400（不静默改成别的模式）")
    void rejectsDisallowedMode() throws Exception {
        createUser(9_790_181L, "it_route_mgr9", BRANCH_MAIN, "MGR");
        createUser(9_790_182L, "it_route_tech9", BRANCH_MAIN, "TECH");
        String managerToken = login("it_route_mgr9");
        String techToken = login("it_route_tech9");
        importManual(managerToken);
        long orderId = fixtureOrder();

        MvcResult result = analyze(techToken, orderId, "AUTO");
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }
}
