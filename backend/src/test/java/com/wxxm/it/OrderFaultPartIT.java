package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 工单故障部件 + 操作能力计划（`ROUND-2` / 2.1 + 七）。
 *
 * <p>要证明的不是"接口能通"，而是三件业务事实：
 * <ol>
 *   <li>3D 部件标记**真的落库**，刷新详情还在，且同一部件不会出现两条（幂等）；</li>
 *   <li>没有诊断录入权限的人**标记不了**（403），不是靠前端藏按钮；</li>
 *   <li>工单详情下发的操作计划里，**主操作唯一**，且不可执行的动作带人话原因。</li>
 * </ol>
 */
class OrderFaultPartIT extends AbstractOrderItSupport {

    private static final long TECH = 9_880_001L;
    private static final long CS = 9_880_002L;
    private static final long ORDER = 9_880_101L;

    private long prepare() throws Exception {
        return prepare(20);
    }

    private long prepare(int orderStatus) throws Exception {
        createUser(TECH, "it_fp_tech", BRANCH_MAIN, "TECH");
        createUser(CS, "it_fp_cs", BRANCH_MAIN, "CS");
        long customerId = 9_880_201L;
        createCustomer(customerId, "IT 故障部件客户", "13988000001");
        long deviceId = 9_880_301L;
        createDevice(deviceId, customerId, "IT-FP-SN-0001", null, null, null);
        jdbc.update("UPDATE device SET brand = ?, model = ?, device_kind = ? WHERE id = ?",
                "Apple", "iPhone 15", "PHONE", deviceId);
        return createOrder(ORDER, customerId, deviceId, BRANCH_MAIN, orderStatus, 0, null, 0);
    }

    @Test
    @DisplayName("标记故障部件：落库、幂等、写进工单详情")
    void markAndListFaultParts() throws Exception {
        long orderId = prepare();
        String techToken = login("it_fp_tech");

        mvc.perform(post("/orders/" + orderId + "/fault-parts")
                        .header("Authorization", "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"partId":"display","partName":"屏幕总成","deviceKind":"PHONE","note":"右上角花屏"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].partId").value("display"))
                .andExpect(jsonPath("$.data[0].partName").value("屏幕总成"));

        // 重复标记：不报错、不产生第二行
        mvc.perform(post("/orders/" + orderId + "/fault-parts")
                        .header("Authorization", "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"partId":"display","partName":"屏幕总成","deviceKind":"PHONE"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));

        Integer rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM order_fault_part WHERE order_id = ?", Integer.class, orderId);
        assertThat(rows).isEqualTo(1);

        // 详情里能看到（3D 面板据此高亮）
        mvc.perform(get("/orders/" + orderId).header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.faultParts[0].partId").value("display"));
    }

    @Test
    @DisplayName("没有诊断权限的岗位不能标记（403，不是静默失败）")
    void requiresDiagnosisPermission() throws Exception {
        long orderId = prepare();
        String csToken = login("it_fp_cs");

        mvc.perform(post("/orders/" + orderId + "/fault-parts")
                        .header("Authorization", "Bearer " + csToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"partId":"battery","partName":"电池","deviceKind":"PHONE"}
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("诊断现象随版本落库并仅由员工详情返回")
    void persistsDiagnosisSymptomForStaff() throws Exception {
        long orderId = prepare();
        String techToken = login("it_fp_tech");
        String symptom = "故障部件：电池。复核电池排线。";
        mvc.perform(post("/orders/" + orderId + "/diagnoses")
                        .header("Authorization", "Bearer " + techToken)
                        .header("Idempotency-Key", "it-fault-parts-diagnosis-v1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"faultType":"电池连接","result":"REPAIRABLE","symptom":"%s",
                                "suggestedAction":"检查电池连接","qcRequired":true,
                                "expectedVersion":0,"requestId":"it-fault-parts-diagnosis-v1"}
                                """.formatted(symptom)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/orders/" + orderId).header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentDiagnosis.symptom").value(symptom));
        mvc.perform(get("/orders/" + orderId).header("Authorization", "Bearer " + customerToken(9_880_201L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentDiagnosis.symptom").doesNotExist());
    }

    @Test
    @DisplayName("取消标记后清单为空")
    void unmark() throws Exception {
        long orderId = prepare();
        String techToken = login("it_fp_tech");
        mvc.perform(post("/orders/" + orderId + "/fault-parts")
                        .header("Authorization", "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"partId":"battery","partName":"电池","deviceKind":"PHONE"}
                                """))
                .andExpect(status().isOk());

        mvc.perform(delete("/orders/" + orderId + "/fault-parts/battery")
                        .header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("故障部件采用订单设备目录，并保留目录名称")
    void validatesOrderDeviceAndUsesCanonicalName() throws Exception {
        long orderId = prepare();
        String techToken = login("it_fp_tech");
        String endpoint = "/orders/" + orderId + "/fault-parts";
        for (String payload : new String[]{
                "{\"partId\":\"display\",\"partName\":\"屏幕\",\"deviceKind\":\"TABLET\"}",
                "{\"partId\":\"laptop-display\",\"partName\":\"屏幕\",\"deviceKind\":\"PHONE\"}",
                "{\"partId\":\"display\",\"partName\":\"屏幕\",\"deviceKind\":\"UNKNOWN\"}"
        }) {
            mvc.perform(post(endpoint).header("Authorization", "Bearer " + techToken)
                            .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_fault_part WHERE order_id = ?", Integer.class,
                orderId)).isZero();

        mvc.perform(post(endpoint).header("Authorization", "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partId\":\"display\",\"partName\":\"旧前端显示名称\",\"deviceKind\":\"PHONE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].partName").value("屏幕总成"));
    }

    @Test
    @DisplayName("历史记录部件 ID 冲突但设备形态不同：拒绝伪幂等成功")
    void shouldRejectWrongKindHistoricalCollision() throws Exception {
        long orderId = prepare();
        String token = login("it_fp_tech");
        jdbc.update("""
                INSERT INTO order_fault_part(order_id,part_id,part_name,device_kind,created_by)
                VALUES (?, 'display','旧平板屏幕','TABLET','it')
                """, orderId);
        mvc.perform(post("/orders/" + orderId + "/fault-parts").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partId\":\"display\",\"partName\":\"屏幕\",\"deviceKind\":\"PHONE\"}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT device_kind FROM order_fault_part WHERE order_id=? AND part_id='display'",
                String.class, orderId)).isEqualTo("TABLET");
    }

    @Test
    @DisplayName("同设备有故障部件历史：更改设备形态被拒绝且订单版本不变")
    void shouldRejectDeviceKindChangeWithHistoricalFault() throws Exception {
        long orderId = prepare();
        String tech = login("it_fp_tech");
        mvc.perform(post("/orders/" + orderId + "/fault-parts").header("Authorization", "Bearer " + tech)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partId\":\"display\",\"partName\":\"屏幕\",\"deviceKind\":\"PHONE\"}"))
                .andExpect(status().isOk());
        createUser(9_880_003L, "it_fp_admin", BRANCH_MAIN, "ADMIN");
        String admin = login("it_fp_admin");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/orders/" + orderId)
                        .header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"requestId\":\"" + java.util.UUID.randomUUID().toString().replace("-", "")
                                + "\",\"device\":{\"deviceKind\":\"TABLET\"}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(4103));
        assertThat(jdbc.queryForObject("SELECT device_kind FROM device WHERE id=?", String.class, 9_880_301L))
                .isEqualTo("PHONE");
        assertThat(jdbc.queryForObject("SELECT version FROM repair_order WHERE id=?", Integer.class, orderId)).isZero();
    }

    @Test
    @DisplayName("受理阶段可查询故障部件，写入和取消均要求进入诊断")
    void onlyDiagnosisCanChangeRecords() throws Exception {
        long orderId = prepare(10);
        String techToken = login("it_fp_tech");
        String endpoint = "/orders/" + orderId + "/fault-parts";
        mvc.perform(get(endpoint).header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(post(endpoint).header("Authorization", "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partId\":\"display\",\"partName\":\"屏幕总成\",\"deviceKind\":\"PHONE\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(delete(endpoint + "/display").header("Authorization", "Bearer " + techToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("操作计划：受理阶段主操作是「开始检测」，无权限岗位不可执行")
    void capabilityPlanInDetail() throws Exception {
        createUser(TECH, "it_fp_tech", BRANCH_MAIN, "TECH");
        createUser(CS, "it_fp_cs", BRANCH_MAIN, "CS");
        long customerId = 9_880_202L;
        createCustomer(customerId, "IT 能力计划客户", "13988000002");
        long deviceId = 9_880_302L;
        createDevice(deviceId, customerId, "IT-FP-SN-0002", null, null, null);
        // S10 已受理：主操作应当是「开始检测」
        long orderId = createOrder(9_880_102L, customerId, deviceId, BRANCH_MAIN, 10, 0, null, 0);
        String techToken = login("it_fp_tech");

        MvcResult result = mvc.perform(get("/orders/" + orderId).header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.capability.stageLabel").value("受理"))
                .andReturn();

        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String primary = JsonPath.read(body, "$.data.capability.primaryAction");
        assertThat(primary).isEqualTo("START_DIAGNOSIS");

        // 无诊断权限的岗位：同一张单，主操作不可执行（permitted=false）
        String csToken = login("it_fp_cs");
        MvcResult csResult = mvc.perform(get("/orders/" + orderId).header("Authorization", "Bearer " + csToken))
                .andExpect(status().isOk())
                .andReturn();
        String csBody = csResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        // 过滤器返回数组，取第一条（同一 code 在闭集里只会出现一次）
        java.util.List<Boolean> permitted = JsonPath.read(csBody,
                "$.data.capability.actions[?(@.code=='START_DIAGNOSIS')].permitted");
        assertThat(permitted).containsExactly(false);
    }
}
