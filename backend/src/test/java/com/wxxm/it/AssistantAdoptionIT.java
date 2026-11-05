package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.wxxm.service.model.FakeChatProvider;
import com.wxxm.service.model.LlmProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 建议采纳集成测试（`T-P504` / `ADR-0075`）。
 *
 * <p>要证明：
 * <ol>
 *   <li>采纳只产生**草稿**（不改变工单状态/质保/报价）；</li>
 *   <li>草稿保留来源消息、建议下标、真实 chunkId、采纳人与时间；</li>
 *   <li>重复采纳幂等（同一 id），越权/越界被拒，无来源建议被拒；</li>
 *   <li>正式诊断仍走 `POST /orders/{id}/diagnoses`，成功后回填 `appliedRevisionId`；
 *       同一草稿不能重复使用。</li>
 * </ol>
 */
@DisplayName("P5 二轮：AI 建议采纳（草稿）")
class AssistantAdoptionIT extends AbstractOrderItSupport {

    @Autowired
    private LlmProvider llmProvider;

    private static final String MANUAL = """
            # ITBRAND ITMODEL 屏幕维修手册（采纳）
            ## 显示异常
            屏幕出现彩色竖线时，先断电重压排线座；仍存在则更换屏幕总成。
            """;

    @AfterEach
    void resetFake() {
        ((FakeChatProvider) llmProvider).setMode("ok");
    }

    private void importManual(String managerToken) throws Exception {
        MvcResult result = mvc.perform(multipart("/knowledge/documents")
                        .file(new MockMultipartFile("file", "it-adopt-manual.md", "text/markdown",
                                MANUAL.getBytes(StandardCharsets.UTF_8)))
                        .param("title", "IT 采纳测试手册")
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
        long customerId = createCustomer(9_786_001L, "IT 采纳客户", "13900000331");
        long deviceId = createDevice(9_787_001L, customerId, "ITSN-ADOPT-1", null, null, null);
        long orderId = createOrder(9_788_001L, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);
        jdbc.update("UPDATE repair_order SET fault_desc = '屏幕出现彩色竖线' WHERE id = ?", orderId);
        return orderId;
    }

    private long createConversation(String token, long orderId) throws Exception {
        MvcResult result = mvc.perform(post("/assistant/orders/" + orderId + "/conversations")
                        .contentType("application/json").content("{}")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.id")).longValue();
    }

    private long askAndGetAssistantMessage(String token, long conversationId) throws Exception {
        MvcResult result = mvc.perform(post("/assistant/conversations/" + conversationId + "/messages")
                        .contentType("application/json")
                        .content("{\"question\":\"屏幕出现彩色竖线该怎么排查\"}")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(body, "$.code")).isEqualTo(0);
        return ((Number) JsonPath.read(body, "$.data.assistantMessage.id")).longValue();
    }

    private MvcResult adopt(String token, long messageId, String kind, int index) throws Exception {
        return mvc.perform(post("/assistant/messages/" + messageId + "/adoptions")
                        .contentType("application/json")
                        .content("{\"kind\":\"" + kind + "\",\"index\":" + index + "}")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    @Test
    @DisplayName("采纳：生成草稿并保留真实 chunkId；重复点击幂等")
    void shouldAdoptIdempotentlyWithEvidence() throws Exception {
        createUser(9_785_001L, "it_adopt_mgr", BRANCH_MAIN, "MGR");
        createUser(9_785_002L, "it_adopt_tech", BRANCH_MAIN, "TECH");
        String managerToken = login("it_adopt_mgr");
        String techToken = login("it_adopt_tech");
        importManual(managerToken);
        long orderId = fixtureOrder();
        long conversationId = createConversation(techToken, orderId);
        long messageId = askAndGetAssistantMessage(techToken, conversationId);

        MvcResult result = adopt(techToken, messageId, "INSPECTION_STEP", 0);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(body, "$.code")).isEqualTo(0);
        assertThat((String) JsonPath.read(body, "$.data.status")).isEqualTo("DRAFT");
        assertThat((String) JsonPath.read(body, "$.data.suggestionText")).isNotBlank();
        assertThat((String) JsonPath.read(body, "$.data.draftText")).isEqualTo(JsonPath.read(body, "$.data.suggestionText"));
        assertThat((Integer) JsonPath.read(body, "$.data.chunkIds.length()")).isPositive();
        long adoptionId = ((Number) JsonPath.read(body, "$.data.id")).longValue();

        // 工单状态不变（采纳不是业务动作）
        assertThat(statusOf(orderId)).isEqualTo(10);

        MvcResult again = adopt(techToken, messageId, "INSPECTION_STEP", 0);
        assertThat((Integer) JsonPath.read(again.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.id")).isEqualTo((int) adoptionId);
        Long rows = jdbc.queryForObject("SELECT COUNT(*) FROM assistant_adoption WHERE order_id = ?",
                Long.class, orderId);
        assertThat(rows).isEqualTo(1L);
    }

    @Test
    @DisplayName("越界下标 → 400；无来源建议 → 200 + 4103；跨网点 → 403")
    void shouldRejectInvalidOrUnauthorizedAdoption() throws Exception {
        createBranch(9_789_000L, "ITADB2");
        createUser(9_785_011L, "it_adopt_mgr2", BRANCH_MAIN, "MGR");
        createUser(9_785_012L, "it_adopt_tech2", BRANCH_MAIN, "TECH");
        createUser(9_785_013L, "it_adopt_tech_b2", 9_789_000L, "TECH");
        String managerToken = login("it_adopt_mgr2");
        String techToken = login("it_adopt_tech2");
        String otherToken = login("it_adopt_tech_b2");
        importManual(managerToken);
        long orderId = fixtureOrder();
        long conversationId = createConversation(techToken, orderId);
        long messageId = askAndGetAssistantMessage(techToken, conversationId);

        MvcResult outOfRange = adopt(techToken, messageId, "INSPECTION_STEP", 99);
        assertThat(outOfRange.getResponse().getStatus()).isEqualTo(400);

        assertThat(adopt(otherToken, messageId, "INSPECTION_STEP", 0).getResponse().getStatus())
                .isEqualTo(403);

        // 无引用版本：所有建议都 unverified → 不允许变成诊断草稿
        ((FakeChatProvider) llmProvider).setMode("no-citations");
        long conversation2 = createConversation(techToken, orderId);
        long message2 = askAndGetAssistantMessage(techToken, conversation2);
        MvcResult unverified = adopt(techToken, message2, "REPAIR_SUGGESTION", 0);
        assertThat(unverified.getResponse().getStatus()).isEqualTo(200);
        assertThat((Integer) JsonPath.read(unverified.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.code")).isEqualTo(4103);
    }

    @Test
    @DisplayName("草稿可编辑；正式诊断回填 appliedRevisionId；同一草稿不能重复使用")
    void shouldApplyDraftToDiagnosisOnce() throws Exception {
        createUser(9_785_021L, "it_adopt_mgr3", BRANCH_MAIN, "MGR");
        createUser(9_785_022L, "it_adopt_tech3", BRANCH_MAIN, "TECH");
        String managerToken = login("it_adopt_mgr3");
        String techToken = login("it_adopt_tech3");
        importManual(managerToken);
        long orderId = fixtureOrder();
        long conversationId = createConversation(techToken, orderId);
        long messageId = askAndGetAssistantMessage(techToken, conversationId);
        long adoptionId = ((Number) JsonPath.read(adopt(techToken, messageId, "REPAIR_SUGGESTION", 0)
                .getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.id")).longValue();

        mvc.perform(patch("/assistant/adoptions/" + adoptionId)
                        .contentType("application/json")
                        .content("{\"draftText\":\"断电后更换屏幕总成并复测\"}")
                        .header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.draftText").value("断电后更换屏幕总成并复测"));

        String diagnosisBody = """
                {"faultType":"屏幕显示异常","result":"REPAIRABLE",
                 "suggestedAction":"更换屏幕总成并复测","requestId":"%s","adoptionId":%d}
                """.formatted(newRequestId(), adoptionId);
        MvcResult created = mvc.perform(post("/orders/" + orderId + "/diagnoses")
                        .contentType("application/json").content(diagnosisBody)
                        .header("Idempotency-Key", newIdemKey())
                        .header("Authorization", "Bearer " + techToken))
                .andReturn();
        String createdBody = created.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(createdBody, "$.code")).isEqualTo(0);
        long revisionId = ((Number) JsonPath.read(createdBody, "$.data.revisionId")).longValue();

        Integer status = jdbc.queryForObject("SELECT status FROM assistant_adoption WHERE id = ?",
                Integer.class, adoptionId);
        Long applied = jdbc.queryForObject("SELECT applied_revision_id FROM assistant_adoption WHERE id = ?",
                Long.class, adoptionId);
        assertThat(status).isEqualTo(2);
        assertThat(applied).isEqualTo(revisionId);

        // 同一草稿第二次使用：不同幂等键 → 4103，且不新增诊断版本
        String secondBody = """
                {"faultType":"屏幕显示异常","result":"REPAIRABLE",
                 "suggestedAction":"再次使用同一草稿","requestId":"%s","adoptionId":%d}
                """.formatted(newRequestId(), adoptionId);
        MvcResult second = mvc.perform(post("/orders/" + orderId + "/diagnoses")
                        .contentType("application/json").content(secondBody)
                        .header("Idempotency-Key", newIdemKey())
                        .header("Authorization", "Bearer " + techToken))
                .andReturn();
        assertThat((Integer) JsonPath.read(second.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.code")).isEqualTo(4103);
        Long revisions = jdbc.queryForObject(
                "SELECT COUNT(*) FROM diagnosis_revision WHERE order_id = ?", Long.class, orderId);
        assertThat(revisions).isEqualTo(1L);
    }
}
