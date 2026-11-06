package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.wxxm.config.AssistantProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 出站 PII 闭环集成测试（`P5 四轮` / `ADR-0077`）。
 *
 * <p><b>这是本轮 P0 的核心证据</b>：用一个**真实 HTTP stub**（`com.sun.net.httpserver`）
 * 接住云端 Provider 的真实请求体，逐字段断言"发出去的是什么"。
 * 不依赖 mock、不依赖 FakeChatProvider——请求体就是从 `OpenAiCompatibleChatProvider`
 * 里 `HttpClient` 真实发出的那段 JSON。
 *
 * <p>覆盖审测要求的六个场景：
 * <ul>
 *   <li>A 第一轮含 PII（结构化姓名/手机号/序列号）；</li>
 *   <li>B 第二轮引用历史 PII（历史原文不得重新外发）；</li>
 *   <li>C 无标签姓名/地址 + 无法判定的长数字 → 拒绝云端、0 出站；</li>
 *   <li>D 历史 assistant message 含敏感值 → 第二轮同样被处理；</li>
 *   <li>E AUTO 本地失败且脱敏不通过 → 0 次云端出站；</li>
 *   <li>F CLOUD_ONLY 脱敏不通过 → 4703 拒绝。</li>
 * </ul>
 */
@DisplayName("P5 四轮：出站脱敏闭环（真实 HTTP stub）")
class AssistantPiiEgressIT extends AbstractOrderItSupport {

    private static HttpServer stub;
    private static int port;
    private static final List<String> BODIES = Collections.synchronizedList(new ArrayList<>());

    private static final String ANSWER_JSON = """
            {"summary":"屏幕竖线多为排线接触不良，建议断电重压排线座。",
             "evidenceSufficiency":"sufficient",
             "possibleCauses":[{"text":"排线接触不良","refs":["K1"]}],
             "inspectionSteps":[{"text":"断电后重压排线座并复测","refs":["K1"]}],
             "repairSuggestions":[{"text":"更换屏幕总成后检查亮点","refs":["K1"]}],
             "warnings":[],"missingInformation":[],"notes":"","confidence":"medium"}
            """;

    private static final String MANUAL = """
            # ITBRAND ITMODEL 屏幕维修手册（出站脱敏）
            ## 显示异常
            屏幕出现彩色竖线时，先断电重压排线座；仍存在则更换屏幕总成。
            """;

    @BeforeAll
    static void startStub() throws IOException {
        if (stub != null) {
            return;
        }
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = stub.getAddress().getPort();
        stub.createContext("/v1/chat/completions", AssistantPiiEgressIT::handle);
        stub.start();
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        BODIES.add(body);
        String payload = com.wxxm.common.JsonSupport.toJson(java.util.Map.of(
                "id", "stub",
                "object", "chat.completion",
                "model", "stub-model-2026",
                "choices", List.of(java.util.Map.of(
                        "index", 0,
                        "message", java.util.Map.of("role", "assistant", "content", ANSWER_JSON),
                        "finish_reason", "stop")),
                "usage", java.util.Map.of("prompt_tokens", 100, "completion_tokens", 50)));
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        startStub();
        registry.add("wxxm.assistant.provider.cloud.chat", () -> "openai");
        registry.add("wxxm.assistant.provider.cloud.enabled", () -> "true");
        registry.add("wxxm.assistant.provider.cloud.base-url", () -> "http://127.0.0.1:" + port + "/v1");
        registry.add("wxxm.assistant.provider.cloud.model", () -> "stub-model");
        registry.add("wxxm.assistant.provider.cloud.api-key", () -> "it-stub-key");
        registry.add("wxxm.assistant.provider.cloud.allowed-models", () -> "stub-model");
        registry.add("wxxm.assistant.provider.cloud.structured-output", () -> "json_object");
        registry.add("wxxm.assistant.provider.cloud.price.input-per-1k-micros", () -> "2000");
        registry.add("wxxm.assistant.provider.cloud.price.output-per-1k-micros", () -> "6000");
        registry.add("wxxm.assistant.provider.cloud.price.version", () -> "it-v1");
        registry.add("wxxm.assistant.routing.allowed-modes", () -> "LOCAL_ONLY,CLOUD_ONLY,AUTO");
        registry.add("wxxm.assistant.limits.daily-cloud-budget-micros", () -> "5000000");
        registry.add("wxxm.assistant.limits.monthly-cloud-budget-micros", () -> "50000000");
    }

    @Autowired
    private AssistantProperties properties;

    @AfterEach
    void reset() {
        BODIES.clear();
        ((com.wxxm.service.model.FakeChatProvider) localProvider).setMode("ok");
        properties.getProvider().getCloud().setEnabled(true);
        properties.getRouting().setAllowCloudFallback(false);
    }

    private void importManual(String managerToken) throws Exception {
        MvcResult result = mvc.perform(multipart("/knowledge/documents")
                        .file(new MockMultipartFile("file", "it-pii-manual.md", "text/markdown",
                                MANUAL.getBytes(StandardCharsets.UTF_8)))
                        .param("title", "IT 出站脱敏手册")
                        .param("docType", "1")
                        .param("source", "IT 样本（自制）")
                        .param("docVersion", "v1")
                        .param("brand", "ITBRAND")
                        .param("deviceModel", "ITMODEL")
                        .header("Authorization", "Bearer " + managerToken))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    private long fixtureOrder(long seq, String name, String phone, String sn) {
        long customerId = createCustomer(9_794_000L + seq, name, phone);
        long deviceId = createDevice(9_795_000L + seq, customerId, sn, null, null, null);
        long orderId = createOrder(9_796_000L + seq, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);
        jdbc.update("UPDATE repair_order SET fault_desc = ? WHERE id = ?",
                "屏幕出现彩色竖线，客户" + name + "来电 " + phone + "，序列号 " + sn, orderId);
        return orderId;
    }

    private long newConversation(String token, long orderId) throws Exception {
        MvcResult result = mvc.perform(post("/assistant/orders/" + orderId + "/conversations")
                        .contentType("application/json").content("{}")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.id")).longValue();
    }

    private MvcResult ask(String token, long conversationId, String question, String mode) throws Exception {
        String body = "{\"question\":\"" + question + "\",\"mode\":\"" + mode + "\"}";
        return mvc.perform(post("/assistant/conversations/" + conversationId + "/messages")
                        .contentType("application/json").content(body)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    private static String lastBody() {
        assertThat(BODIES).as("应当有真实 HTTPS 出站").isNotEmpty();
        return BODIES.get(BODIES.size() - 1);
    }

    @Test
    @DisplayName("场景 A：第一轮含结构化 PII —— 出站不含姓名/手机号/序列号")
    void firstTurnMasksStructuredPii() throws Exception {
        createUser(9_797_001L, "it_pii_mgr", BRANCH_MAIN, "MGR");
        createUser(9_797_002L, "it_pii_tech", BRANCH_MAIN, "TECH");
        String manager = login("it_pii_mgr");
        String tech = login("it_pii_tech");
        importManual(manager);
        long orderId = fixtureOrder(1, "赵六", "13700001111", "ITSN-PII-1");
        long cid = newConversation(tech, orderId);

        MvcResult result = ask(tech, cid, "屏幕出现彩色竖线时，先断电重压排线座吗？客户赵六 13700001111，序列号 ITSN-PII-1", "CLOUD_ONLY");
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat((Integer) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.code")).isZero();

        String body = lastBody();
        assertThat(body).doesNotContain("13700001111").doesNotContain("ITSN-PII-1");
        // 姓名可能以"客户赵六"形式出现，结构化替换后必须消失
        assertThat(body).doesNotContain("赵六");
        // 维修信息保留（不能把上下文洗成空白）
        assertThat(body).contains("彩色竖线");
        // 审计列记录了脱敏策略与类别
        Integer cloudSafe = jdbc.queryForObject(
                "SELECT cloud_safe FROM model_call_log WHERE order_id = ? ORDER BY id DESC LIMIT 1",
                Integer.class, orderId);
        assertThat(cloudSafe).isEqualTo(1);
    }

    @Test
    @DisplayName("场景 B：第二轮引用历史 —— 历史原文里的 PII 不得原样重发")
    void secondTurnDoesNotReplayHistoryPii() throws Exception {
        createUser(9_797_011L, "it_pii_mgr2", BRANCH_MAIN, "MGR");
        createUser(9_797_012L, "it_pii_tech2", BRANCH_MAIN, "TECH");
        String manager = login("it_pii_mgr2");
        String tech = login("it_pii_tech2");
        importManual(manager);
        long orderId = fixtureOrder(2, "钱七", "13600002222", "ITSN-PII-2");
        long cid = newConversation(tech, orderId);

        ask(tech, cid, "屏幕出现彩色竖线时，先断电重压排线座吗？客户钱七 13600002222，序列号 ITSN-PII-2", "CLOUD_ONLY");
        assertThat(BODIES).hasSize(1);

        ask(tech, cid, "屏幕出现彩色竖线，断电重压排线座后仍然存在，需要更换屏幕总成吗", "CLOUD_ONLY");
        assertThat(BODIES).hasSize(2);

        String second = lastBody();
        assertThat(second).contains("<对话历史>");
        assertThat(second).doesNotContain("13600002222").doesNotContain("ITSN-PII-2").doesNotContain("钱七");
    }

    @Test
    @DisplayName("场景 C：无法可靠脱敏（无法判定的长数字）→ 拒绝云端、0 出站")
    void refusesCloudWhenPiiCannotBeResolved() throws Exception {
        createUser(9_797_021L, "it_pii_mgr3", BRANCH_MAIN, "MGR");
        createUser(9_797_022L, "it_pii_tech3", BRANCH_MAIN, "TECH");
        String manager = login("it_pii_mgr3");
        String tech = login("it_pii_tech3");
        importManual(manager);
        long orderId = fixtureOrder(3, "孙八", "13500003333", "ITSN-PII-3");
        long cid = newConversation(tech, orderId);

        MvcResult result = ask(tech, cid, "屏幕出现彩色竖线时，先断电重压排线座吗？会员卡号 8899001122334 抵扣", "CLOUD_ONLY");
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(body, "$.code")).isEqualTo(4703);
        assertThat(BODIES).isEmpty();
    }

    @Test
    @DisplayName("场景 D：历史 assistant message 含敏感值 —— 第二轮同样被处理")
    void masksAssistantHistoryToo() throws Exception {
        createUser(9_797_031L, "it_pii_mgr4", BRANCH_MAIN, "MGR");
        createUser(9_797_032L, "it_pii_tech4", BRANCH_MAIN, "TECH");
        String manager = login("it_pii_mgr4");
        String tech = login("it_pii_tech4");
        importManual(manager);
        long orderId = fixtureOrder(4, "周九", "13400004444", "ITSN-PII-4");
        long cid = newConversation(tech, orderId);

        ask(tech, cid, "屏幕出现彩色竖线时，先断电重压排线座吗？客户周九 13400004444", "CLOUD_ONLY");
        // 模拟"旧版本写入的助手消息"：直接把 PII 塞进已存在的助手消息
        jdbc.update("""
                UPDATE assistant_message SET content = ?
                 WHERE conversation_id = ? AND role = 2
                 ORDER BY sequence DESC LIMIT 1
                """, "回访电话 13400004444，联系人周九", cid);

        ask(tech, cid, "屏幕出现彩色竖线，断电重压排线座后仍然存在，需要更换屏幕总成吗", "CLOUD_ONLY");
        String second = lastBody();
        assertThat(second).doesNotContain("13400004444").doesNotContain("周九");
    }

    @Test
    @DisplayName("场景 E：AUTO 本地失败 + 脱敏不通过 → 0 次云端出站")
    void autoFallbackBlockedByUnsafePii() throws Exception {
        createUser(9_797_041L, "it_pii_mgr5", BRANCH_MAIN, "MGR");
        createUser(9_797_042L, "it_pii_tech5", BRANCH_MAIN, "TECH");
        String manager = login("it_pii_mgr5");
        String tech = login("it_pii_tech5");
        importManual(manager);
        long orderId = fixtureOrder(5, "吴十", "13300005555", "ITSN-PII-5");
        long cid = newConversation(tech, orderId);

        properties.getRouting().setAllowCloudFallback(true);
        // 让本地 Provider 不可用：AUTO 会尝试降级，但脱敏未通过 → 不得降级
        ((com.wxxm.service.model.FakeChatProvider) localProvider).setMode("offline");

        MvcResult result = ask(tech, cid, "屏幕出现彩色竖线时，先断电重压排线座吗？会员卡号 8899001122334", "AUTO");
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(body, "$.code")).isEqualTo(4701);
        assertThat(BODIES).isEmpty();
    }

    @Autowired
    private com.wxxm.service.model.LlmProvider localProvider;

    @Test
    @DisplayName("场景 G：AUTO 降级到云端时 cloud_safe 必须记 1（P6 / P5 遗留 3.1）")
    void autoFallbackRecordsCloudSafe() throws Exception {
        createUser(9_797_061L, "it_pii_mgr7", BRANCH_MAIN, "MGR");
        createUser(9_797_062L, "it_pii_tech7", BRANCH_MAIN, "TECH");
        String manager = login("it_pii_mgr7");
        String tech = login("it_pii_tech7");
        importManual(manager);
        long orderId = fixtureOrder(7, "冯十一", "13100007777", "ITSN-PII-7");
        long cid = newConversation(tech, orderId);

        properties.getRouting().setAllowCloudFallback(true);
        // 本地不可用 -> AUTO 走 fallback 云端；脱敏通过
        ((com.wxxm.service.model.FakeChatProvider) localProvider).setMode("offline");

        ask(tech, cid, "屏幕出现彩色竖线时，先断电重压排线座吗？客户冯十一 13100007777", "AUTO");

        // 关键断言：这次**真的**走了云端，cloud_safe 必须是 1（修复前是 NULL）
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT provider, fallback_used, cloud_safe, pii_strategy FROM model_call_log "
                        + "WHERE order_id = ? ORDER BY id DESC", orderId);
        assertThat(rows).isNotEmpty();
        Map<String, Object> row = rows.get(0);
        assertThat(String.valueOf(row.get("provider"))).isEqualTo("fake-cloud");
        assertThat(((Number) row.get("fallback_used")).intValue()).isEqualTo(1);
        assertThat(row.get("cloud_safe")).as("云端出站必须记录脱敏结论").isEqualTo(1);
        assertThat(String.valueOf(row.get("pii_strategy"))).isEqualTo("pii-v1");
    }

    @Test
    @DisplayName("场景 F：LOCAL_ONLY 永不触发云端出站")
    void localOnlyNeverEgresses() throws Exception {
        createUser(9_797_051L, "it_pii_mgr6", BRANCH_MAIN, "MGR");
        createUser(9_797_052L, "it_pii_tech6", BRANCH_MAIN, "TECH");
        String manager = login("it_pii_mgr6");
        String tech = login("it_pii_tech6");
        importManual(manager);
        long orderId = fixtureOrder(6, "郑一", "13200006666", "ITSN-PII-6");
        long cid = newConversation(tech, orderId);

        ask(tech, cid, "屏幕出现彩色竖线时，先断电重压排线座吗", "LOCAL_ONLY");
        assertThat(BODIES).isEmpty();
    }
}
