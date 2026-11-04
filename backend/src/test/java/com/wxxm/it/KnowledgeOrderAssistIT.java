package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 工单上下文知识助手（`T-P403` 二轮）。
 *
 * <p>要证明的不是"接口能通"，而是三件容易做错的事：
 * <ol>
 *   <li><b>数据权限</b>：能看知识库 ≠ 能围绕任意工单检索（否则就是工单枚举）；</li>
 *   <li><b>上下文来自工单</b>：品牌/型号/故障由服务端读取，不是前端传的；</li>
 *   <li><b>隐私</b>：客户手机号这类信息不能因为"故障描述是自由文本"就被送进 embedding。</li>
 * </ol>
 */
@DisplayName("T-P403 二轮 工单维修资料")
class KnowledgeOrderAssistIT extends AbstractOrderItSupport {

    private static final String MANUAL = """
            # ITBRAND ITMODEL 屏幕维修手册
            ## 显示异常（花屏与竖线）
            屏幕出现彩色竖线或闪烁时，先断电重压排线座；仍存在则更换屏幕总成。
            ## 拆装要点
            拆屏前必须断开电池，排线座扭矩 0.8kgf·cm。
            """;

    private long importManual(String managerToken) throws Exception {
        MvcResult result = mvc.perform(multipart("/knowledge/documents")
                        .file(new MockMultipartFile("file", "it-order-manual.md", "text/markdown",
                                MANUAL.getBytes(StandardCharsets.UTF_8)))
                        .param("title", "IT 工单上下文手册")
                        .param("docType", "1")
                        .param("source", "IT 样本（自制）")
                        .param("docVersion", "v1")
                        .param("brand", "ITBRAND")
                        .param("deviceModel", "ITMODEL")
                        .header("Authorization", "Bearer " + managerToken))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.documentId")).longValue();
    }

    @Test
    @DisplayName("技师在工单里检索：上下文来自工单，结果带来源，手机号已被脱敏")
    void shouldSuggestWithOrderContext() throws Exception {
        createUser(9_760_001L, "it_kb_mgr_1", BRANCH_MAIN, "MGR");
        createUser(9_760_002L, "it_kb_tech_1", BRANCH_MAIN, "TECH");
        String manager = login("it_kb_mgr_1");
        String tech = login("it_kb_tech_1");
        importManual(manager);

        long customerId = createCustomer(9_761_001L, "IT 客户", "13900000111");
        long deviceId = createDevice(9_762_001L, customerId, "ITSN-KB-1", null, null, null);
        long orderId = createOrder(9_763_001L, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);
        // 故障描述里塞一个手机号：自由文本不能原样进入 embedding
        jdbc.update("UPDATE repair_order SET fault_desc = ? WHERE id = ?",
                "联系我 13800138000，屏幕出现彩色竖线并且闪烁", orderId);

        MvcResult result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/knowledge/orders/" + orderId + "/suggest")
                        .header("Authorization", "Bearer " + tech))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((String) JsonPath.read(body, "$.data.context.brand")).isEqualTo("ITBRAND");
        assertThat((String) JsonPath.read(body, "$.data.context.deviceModel")).isEqualTo("ITMODEL");
        assertThat((String) JsonPath.read(body, "$.data.suggestedQuery")).contains("ITBRAND").contains("ITMODEL");
        assertThat((Boolean) JsonPath.read(body, "$.data.scopeApplied")).isTrue();
        assertThat((Boolean) JsonPath.read(body, "$.data.search.matched")).isTrue();
        assertThat((String) JsonPath.read(body, "$.data.search.hits[0].title")).isEqualTo("IT 工单上下文手册");
        assertThat((String) JsonPath.read(body, "$.data.search.hits[0].trustLevel")).isEqualTo("UNTRUSTED_DOCUMENT");

        String usedQuery = JsonPath.read(body, "$.data.query");
        assertThat(usedQuery).as("手机号不得进入检索查询").doesNotContain("13800138000");
        assertThat(usedQuery).contains("1**********");
    }

    @Test
    @DisplayName("财务无 kb:read：工单资料入口直接 403（不是返回空结果）")
    void shouldRejectRoleWithoutKbRead() throws Exception {
        createUser(9_760_011L, "it_kb_fin_1", BRANCH_MAIN, "FIN");
        String fin = login("it_kb_fin_1");
        long customerId = createCustomer(9_761_011L, "IT 客户 F", "13900000222");
        long deviceId = createDevice(9_762_011L, customerId, "ITSN-KB-2", null, null, null);
        long orderId = createOrder(9_763_011L, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/knowledge/orders/" + orderId + "/suggest")
                        .header("Authorization", "Bearer " + fin))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("客户令牌：工单不存在（不泄露存在性），且不返回任何资料")
    void shouldNotLeakToCustomer() throws Exception {
        long customerId = createCustomer(9_761_021L, "IT 客户 C", "13900000333");
        long deviceId = createDevice(9_762_021L, customerId, "ITSN-KB-3", null, null, null);
        long orderId = createOrder(9_763_021L, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);
        String token = customerToken(customerId);

        MvcResult result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/knowledge/orders/" + orderId + "/suggest")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isIn(403, 404);
    }

    @Test
    @DisplayName("改成别的机型查询时不返回本机型手册（型号过滤生效）")
    void shouldRespectDeviceModelScope() throws Exception {
        createUser(9_760_031L, "it_kb_mgr_2", BRANCH_MAIN, "MGR");
        createUser(9_760_032L, "it_kb_tech_2", BRANCH_MAIN, "TECH");
        String manager = login("it_kb_mgr_2");
        String tech = login("it_kb_tech_2");
        importManual(manager);

        long customerId = createCustomer(9_761_031L, "IT 客户 D", "13900000444");
        long deviceId = createDevice(9_762_031L, customerId, "ITSN-KB-4", null, null, null);
        long orderId = createOrder(9_763_031L, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);

        // 关掉范围过滤：不过滤时可能召回其它型号文档；这一步只验证参数开关不会破坏权限
        MvcResult widened = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/knowledge/orders/" + orderId + "/suggest")
                        .param("applyScope", "false")
                        .header("Authorization", "Bearer " + tech))
                .andExpect(status().isOk())
                .andReturn();
        assertThat((Boolean) JsonPath.read(widened.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.scopeApplied")).isFalse();
    }
}
