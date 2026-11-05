package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 对话持久化与权限集成测试（`T-P502` / `ADR-0075`）。
 *
 * <p>要证明的五件事：
 * <ol>
 *   <li>对话依附工单，创建/列表/详情/追问/关闭全链路可用；</li>
 *   <li>消息序号唯一且有序（`uk_am_conv_seq`）；</li>
 *   <li>追问时历史进入 Prompt（fake provider 的 follow-up 文案可判别）；</li>
 *   <li>权限四层：assistant:use、工单读/写、网点数据范围、客户主体；</li>
 *   <li>关闭后不能继续追问（200 + 4103），不是 500。</li>
 * </ol>
 */
@DisplayName("P5 二轮：助手对话持久化与权限")
class AssistantConversationIT extends AbstractOrderItSupport {

    private static final String MANUAL = """
            # ITBRAND ITMODEL 屏幕维修手册（对话）
            ## 显示异常
            屏幕出现彩色竖线或闪烁时，先断电重压排线座；仍存在则更换屏幕总成。
            ## 拆装要点
            拆屏前必须断开电池。
            ## 更换后检查
            更换屏幕总成后要检查排线座、电池连接与触控是否正常。
            """;

    private void importManual(String managerToken) throws Exception {
        MvcResult result = mvc.perform(multipart("/knowledge/documents")
                        .file(new MockMultipartFile("file", "it-conv-manual.md", "text/markdown",
                                MANUAL.getBytes(StandardCharsets.UTF_8)))
                        .param("title", "IT 对话测试手册")
                        .param("docType", "1")
                        .param("source", "IT 样本（自制）")
                        .param("docVersion", "v1")
                        .param("brand", "ITBRAND")
                        .param("deviceModel", "ITMODEL")
                        .header("Authorization", "Bearer " + managerToken))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(body, "$.code")).isZero();
        assertThat((Integer) JsonPath.read(body, "$.data.status")).isEqualTo(2);
    }

    private long fixtureOrder() {
        long customerId = createCustomer(9_781_001L, "IT 对话客户", "13900000221");
        long deviceId = createDevice(9_782_001L, customerId, "ITSN-CONV-1", null, null, null);
        long orderId = createOrder(9_783_001L, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);
        jdbc.update("UPDATE repair_order SET fault_desc = ? WHERE id = ?",
                "屏幕出现彩色竖线，客户电话 13800138001", orderId);
        return orderId;
    }

    private long createConversation(String token, long orderId) throws Exception {
        MvcResult result = mvc.perform(post("/assistant/orders/" + orderId + "/conversations")
                        .contentType("application/json").content("{}")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.id")).longValue();
    }

    private MvcResult ask(String token, long conversationId, String question) throws Exception {
        String body = "{\"question\":\"" + question + "\"}";
        return mvc.perform(post("/assistant/conversations/" + conversationId + "/messages")
                        .contentType("application/json").content(body)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    @Test
    @DisplayName("创建 / 列表 / 详情：空对话可读，归属与网点落库")
    void shouldCreateListAndReadConversation() throws Exception {
        createUser(9_780_001L, "it_conv_mgr", BRANCH_MAIN, "MGR");
        createUser(9_780_002L, "it_conv_tech", BRANCH_MAIN, "TECH");
        String managerToken = login("it_conv_mgr");
        String techToken = login("it_conv_tech");
        importManual(managerToken);
        long orderId = fixtureOrder();

        long conversationId = createConversation(techToken, orderId);

        mvc.perform(get("/assistant/orders/" + orderId + "/conversations")
                        .header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(conversationId))
                .andExpect(jsonPath("$.data.records[0].ownerStaffId").value(9_780_002L))
                .andExpect(jsonPath("$.data.records[0].branchId").value(BRANCH_MAIN))
                .andExpect(jsonPath("$.data.records[0].status").value("OPEN"))
                .andExpect(jsonPath("$.data.records[0].mine").value(true));

        mvc.perform(get("/assistant/conversations/" + conversationId)
                        .header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.messages.length()").value(0))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    @DisplayName("追问：用户消息与助手消息各一条，引用绑定真实 chunkId，可恢复")
    void shouldPersistMessagesWithRealCitations() throws Exception {
        createUser(9_780_011L, "it_conv_mgr2", BRANCH_MAIN, "MGR");
        createUser(9_780_012L, "it_conv_tech2", BRANCH_MAIN, "TECH");
        String managerToken = login("it_conv_mgr2");
        String techToken = login("it_conv_tech2");
        importManual(managerToken);
        long orderId = fixtureOrder();
        long conversationId = createConversation(techToken, orderId);

        MvcResult result = ask(techToken, conversationId, "屏幕出现彩色竖线该怎么排查");
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(body, "$.code")).isEqualTo(0);
        assertThat((String) JsonPath.read(body, "$.data.analysis.answerType")).isEqualTo("ANSWERED");
        Number chunkId = JsonPath.read(body, "$.data.analysis.citations[0].chunkId");
        assertThat(chunkId.longValue()).isPositive();
        assertThat((String) JsonPath.read(body, "$.data.assistantMessage.analysis.summary")).contains("排线");

        Long messages = jdbc.queryForObject(
                "SELECT COUNT(*) FROM assistant_message WHERE conversation_id = ?", Long.class, conversationId);
        assertThat(messages).isEqualTo(2L);
        Integer first = jdbc.queryForObject(
                "SELECT sequence FROM assistant_message WHERE conversation_id = ? ORDER BY sequence LIMIT 1",
                Integer.class, conversationId);
        Integer second = jdbc.queryForObject(
                "SELECT sequence FROM assistant_message WHERE conversation_id = ? ORDER BY sequence DESC LIMIT 1",
                Integer.class, conversationId);
        assertThat(first).isEqualTo(1);
        assertThat(second).isEqualTo(2);

        // 恢复历史：详情里能看到结构化回答与真实引用（不是只存文档名）
        mvc.perform(get("/assistant/conversations/" + conversationId)
                        .header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.messages[0].role").value("USER"))
                .andExpect(jsonPath("$.data.messages[1].role").value("ASSISTANT"))
                .andExpect(jsonPath("$.data.messages[1].analysis.citations[0].chunkId").value(chunkId.longValue()));
    }

    @Test
    @DisplayName("多轮：历史进入 Prompt（fake 的 follow-up 文案可判别），消息数 4")
    void shouldCarryHistoryIntoPrompt() throws Exception {
        createUser(9_780_021L, "it_conv_mgr3", BRANCH_MAIN, "MGR");
        createUser(9_780_022L, "it_conv_tech3", BRANCH_MAIN, "TECH");
        String managerToken = login("it_conv_mgr3");
        String techToken = login("it_conv_tech3");
        importManual(managerToken);
        long orderId = fixtureOrder();
        long conversationId = createConversation(techToken, orderId);

        assertThat(ask(techToken, conversationId, "屏幕出现彩色竖线该怎么排查").getResponse().getStatus()).isEqualTo(200);
        MvcResult second = ask(techToken, conversationId, "更换屏幕后要检查什么");
        String body = second.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(body, "$.code")).isEqualTo(0);
        // FakeChatProvider 在检测到 <对话历史> 时返回不同摘要：证明历史真的进了 Prompt
        assertThat((String) JsonPath.read(body, "$.data.analysis.summary")).contains("结合上一轮");

        Long messages = jdbc.queryForObject(
                "SELECT COUNT(*) FROM assistant_message WHERE conversation_id = ?", Long.class, conversationId);
        assertThat(messages).isEqualTo(4L);
    }

    @Test
    @DisplayName("分页：current=1 返回最新一页，按 sequence 升序展示")
    void shouldPageLatestMessagesAscending() throws Exception {
        createUser(9_780_031L, "it_conv_mgr4", BRANCH_MAIN, "MGR");
        createUser(9_780_032L, "it_conv_tech4", BRANCH_MAIN, "TECH");
        String managerToken = login("it_conv_mgr4");
        String techToken = login("it_conv_tech4");
        importManual(managerToken);
        long orderId = fixtureOrder();
        long conversationId = createConversation(techToken, orderId);
        assertThat(ask(techToken, conversationId, "第一次提问").getResponse().getStatus()).isEqualTo(200);

        for (int i = 3; i <= 6; i++) {
            jdbc.update("""
                    INSERT INTO assistant_message (conversation_id, sequence, role, content, citation_count, created_by)
                    VALUES (?, ?, 1, ?, 0, 'it')
                    """, conversationId, i, "补充消息 " + i);
        }

        mvc.perform(get("/assistant/conversations/" + conversationId)
                        .param("current", "1").param("size", "2")
                        .header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(6))
                .andExpect(jsonPath("$.data.messages.length()").value(2))
                .andExpect(jsonPath("$.data.messages[0].sequence").value(5))
                .andExpect(jsonPath("$.data.messages[1].sequence").value(6));
    }

    @Test
    @DisplayName("跨网点：他网点技师读/写对话 → 真实 403")
    void shouldRejectCrossBranch() throws Exception {
        createBranch(9_790_000L, "ITB2");
        createUser(9_780_041L, "it_conv_mgr5", BRANCH_MAIN, "MGR");
        createUser(9_780_042L, "it_conv_tech5", BRANCH_MAIN, "TECH");
        createUser(9_780_043L, "it_conv_tech_b2", 9_790_000L, "TECH");
        String managerToken = login("it_conv_mgr5");
        String techToken = login("it_conv_tech5");
        String otherToken = login("it_conv_tech_b2");
        importManual(managerToken);
        long orderId = fixtureOrder();
        long conversationId = createConversation(techToken, orderId);

        mvc.perform(get("/assistant/conversations/" + conversationId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isForbidden());
        assertThat(ask(otherToken, conversationId, "越权提问").getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("工单隔离：另一张工单的对话列表不包含本单对话")
    void shouldNotLeakConversationsAcrossOrders() throws Exception {
        createUser(9_780_051L, "it_conv_mgr6", BRANCH_MAIN, "MGR");
        createUser(9_780_052L, "it_conv_tech6", BRANCH_MAIN, "TECH");
        String managerToken = login("it_conv_mgr6");
        String techToken = login("it_conv_tech6");
        importManual(managerToken);
        long orderA = fixtureOrder();
        long customerB = createCustomer(9_781_002L, "IT 对话客户B", "13900000222");
        long deviceB = createDevice(9_782_002L, customerB, "ITSN-CONV-2", null, null, null);
        long orderB = createOrder(9_783_002L, customerB, deviceB, BRANCH_MAIN, 10, 1, 0, 0);
        createConversation(techToken, orderA);

        mvc.perform(get("/assistant/orders/" + orderB + "/conversations")
                        .header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    @DisplayName("权限：WH 无 assistant:use → 403；客户令牌 → 403")
    void shouldRequireAssistantPermission() throws Exception {
        createUser(9_780_061L, "it_conv_mgr7", BRANCH_MAIN, "MGR");
        createUser(9_780_062L, "it_conv_tech7", BRANCH_MAIN, "TECH");
        createUser(9_780_063L, "it_conv_wh", BRANCH_MAIN, "WH");
        String managerToken = login("it_conv_mgr7");
        String techToken = login("it_conv_tech7");
        String whToken = login("it_conv_wh");
        importManual(managerToken);
        long orderId = fixtureOrder();
        long conversationId = createConversation(techToken, orderId);

        mvc.perform(get("/assistant/conversations/" + conversationId)
                        .header("Authorization", "Bearer " + whToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/assistant/conversations/" + conversationId)
                        .header("Authorization", "Bearer " + customerToken(9_781_001L)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("已关闭对话：继续追问 → 200 + 4103（不产生消息）")
    void shouldRejectAskOnClosedConversation() throws Exception {
        createUser(9_780_071L, "it_conv_mgr8", BRANCH_MAIN, "MGR");
        createUser(9_780_072L, "it_conv_tech8", BRANCH_MAIN, "TECH");
        String managerToken = login("it_conv_mgr8");
        String techToken = login("it_conv_tech8");
        importManual(managerToken);
        long orderId = fixtureOrder();
        long conversationId = createConversation(techToken, orderId);

        mvc.perform(post("/assistant/conversations/" + conversationId + "/close")
                        .header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));

        MvcResult result = ask(techToken, conversationId, "关闭后还能问吗");
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat((Integer) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.code")).isEqualTo(4103);
        Long messages = jdbc.queryForObject(
                "SELECT COUNT(*) FROM assistant_message WHERE conversation_id = ?", Long.class, conversationId);
        assertThat(messages).isZero();
    }
}
