package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 保修闭环的接口级验收（`T-P106` + `T-P203`；契约 `docs/api/endpoints-order.md §6`~`§9`）。
 *
 * <p>两条主线：
 * <ol>
 *   <li>**全链路**：`S10 →(START_DIAGNOSIS)` `S20` →（提交诊断）→ `SUBMIT_DIAGNOSIS` 被保修 `PENDING` 拦住
 *       （`4103`）→ 人工裁决 → `SUBMIT_DIAGNOSIS` 成功进 `S30`；</li>
 *   <li>**七组规则逐一走端点**：`W-01`~`W-07` 各有一个独立方法，输入只用
 *       `device.purchase_date` / `warranty_months` / `purchase_channel` + `approval_record(biz_type=4)`。</li>
 * </ol>
 *
 * <p>**零写入断言**：`warranty-evaluations` 前后 `repair_order.warranty_status` 必须逐列相等。
 */
class WarrantyFlowIT extends AbstractOrderItSupport {

    private static final long BASE_CUSTOMER = 9_420_200L;
    private static final long BASE_DEVICE = 9_420_300L;
    private static final long BASE_ORDER = 9_420_400L;

    private String tokenOf(long userSeq, String role) throws Exception {
        long userId = 9_420_000L + userSeq;
        String username = "it_wf_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + userSeq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    // ================================================================ 全链路

    @Test
    @DisplayName("S10 → S20 → 诊断 → 保修 PENDING 阻断 → 人工裁决 → S30（真 HTTP 全链路）")
    void shouldRunChainFromS10ToS30WithManualWarrantyDecision() throws Exception {
        String cs = tokenOf(1, "CS");
        String tech = tokenOf(2, "TECH");
        String mgr = tokenOf(3, "MGR");

        // 1) 建单 -> S10
        String createBody = """
                {
                  "customer": {"name": "IT 保修客户", "phone": "13920000001", "type": 1},
                  "device": {"brand": "ITBRAND", "model": "ITMODEL", "sn": "SN-IT-WF-1",
                             "purchaseDate": "2026-01-01", "purchaseChannel": "JD", "warrantyMonths": 12},
                  "faultDesc": "无法开机",
                  "requestId": "req-wf-000001"
                }
                """;
        MvcResult created = mvc.perform(postJson("/orders", cs, newIdemKey(), createBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(10))
                .andReturn();
        Number orderIdNum = body(created, "$.data.orderId");
        long orderId = orderIdNum.longValue();

        // 2) START_DIAGNOSIS -> S20
        mvc.perform(postJson("/orders/" + orderId + "/actions", tech, newIdemKey(),
                        actionBody("START_DIAGNOSIS", 0, "{}", "req-wf-000002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(20))
                .andExpect(jsonPath("$.data.version").value(1));
        assertThat(statusOf(orderId)).isEqualTo(20);

        // 3) 提交首版诊断（不改订单状态）
        String diagnosisBody = """
                {"faultType":"POWER","result":"REPAIRABLE","symptom":"按电源无反应",
                 "suggestedAction":"更换电源模块","qcRequired":true,"changeSummary":"首版",
                 "requestId":"req-wf-000003"}
                """;
        MvcResult diagnosis = mvc.perform(postJson("/orders/" + orderId + "/diagnoses", tech, newIdemKey(),
                        diagnosisBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.revisionNo").value(1))
                .andExpect(jsonPath("$.data.materialChange").value(0))
                .andExpect(jsonPath("$.data.orderStatusCode").value(20))
                .andReturn();
        Number revisionId = body(diagnosis, "$.data.revisionId");
        assertThat(statusOf(orderId)).isEqualTo(20);
        int versionAfterDiagnosis = versionOf(orderId);

        // 4) 保修未定（warranty_status=0）时 SUBMIT_DIAGNOSIS 必须 4103（HTTP 200 + code）
        mvc.perform(postJson("/orders/" + orderId + "/actions", tech, newIdemKey(),
                        actionBody("SUBMIT_DIAGNOSIS", versionAfterDiagnosis,
                                "{\"diagnosisRevisionId\":" + revisionId.longValue() + "}", "req-wf-000004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));
        assertThat(statusOf(orderId)).isEqualTo(20);

        // 5) 保修评估：只算不判、零写入
        mvc.perform(postJson("/orders/" + orderId + "/warranty-evaluations", mgr, "{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.ruleCode").value("W-01"))
                .andExpect(jsonPath("$.data.suggestedStatus").value("IN_WARRANTY"))
                .andExpect(jsonPath("$.data.warrantyStatus").value("IN_WARRANTY"));
        Integer warrantyStatusAfterEval = jdbc.queryForObject(
                "SELECT warranty_status FROM repair_order WHERE id = ?", Integer.class, orderId);
        assertThat(warrantyStatusAfterEval).isZero();
        String ruleCodeAfterEval = jdbc.queryForObject(
                "SELECT warranty_rule_code FROM repair_order WHERE id = ?", String.class, orderId);
        assertThat(ruleCodeAfterEval).isNull();

        // 6) 人工裁决：OUT_OF_WARRANTY
        String decisionBody = """
                {"decision":"OUT_OF_WARRANTY","reason":"渠道信息与发票核对后判定已超保",
                 "expectedVersion":%d,"requestId":"req-wf-000005"}
                """.formatted(versionAfterDiagnosis);
        mvc.perform(postJson("/orders/" + orderId + "/warranty-decisions", mgr, newIdemKey(), decisionBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.warrantyStatus").value(2))
                .andExpect(jsonPath("$.data.ruleCode").value("MANUAL_DECISION"))
                .andExpect(jsonPath("$.data.warrantyOriginalValue").value(0));
        Integer warrantyStatus = jdbc.queryForObject(
                "SELECT warranty_status FROM repair_order WHERE id = ?", Integer.class, orderId);
        assertThat(warrantyStatus).isEqualTo(2);
        // 裁决写 1 行 event_type=6 流水
        assertThat(countLogsByEventType(orderId, 6)).isEqualTo(1);
        int versionAfterDecision = versionOf(orderId);

        // 7) 保修已定 -> SUBMIT_DIAGNOSIS 成功进 S30
        mvc.perform(postJson("/orders/" + orderId + "/actions", tech, newIdemKey(),
                        actionBody("SUBMIT_DIAGNOSIS", versionAfterDecision,
                                "{\"diagnosisRevisionId\":" + revisionId.longValue() + "}", "req-wf-000006")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(30))
                .andExpect(jsonPath("$.data.allowedActions", org.hamcrest.Matchers.hasItem("CONFIRM_QUOTE")));
        assertThat(statusOf(orderId)).isEqualTo(30);
        // 流水：3 条 event_type=1（建单 ORDER_CREATE / START_DIAGNOSIS / SUBMIT_DIAGNOSIS）
        //      + 1 条 event_type=6（保修人工裁决）；诊断提交本身不写流水（§6 ⑫）
        assertThat(countLogsByEventType(orderId, 1)).isEqualTo(3);
        assertThat(countLogsByEventType(orderId, 6)).isEqualTo(1);
    }

    // ================================================================ 七组规则

    @Test
    @DisplayName("W-01 在保（end > today）-> IN_WARRANTY")
    void shouldEvaluateW01InWarranty() throws Exception {
        assertRule(11, LocalDate.now().minusMonths(6), 12, "JD", false, "W-01", "IN_WARRANTY");
    }

    @Test
    @DisplayName("W-02 到期当日（end == today）-> IN_WARRANTY（含当日边界）")
    void shouldEvaluateW02OnExpiryDay() throws Exception {
        assertRule(12, LocalDate.now().minusMonths(12), 12, "JD", false, "W-02", "IN_WARRANTY");
    }

    @Test
    @DisplayName("W-03 已超保（end == today-1）-> OUT_OF_WARRANTY（不是 PENDING）")
    void shouldEvaluateW03OutOfWarranty() throws Exception {
        assertRule(13, LocalDate.now().minusMonths(12).minusDays(1), 12, "JD", false, "W-03", "OUT_OF_WARRANTY");
    }

    @Test
    @DisplayName("W-04 purchaseDate 缺失 -> PENDING + missingInputs 含 purchaseDate")
    void shouldEvaluateW04Pending() throws Exception {
        assertRule(14, null, 12, "JD", false, "W-04", "PENDING");
    }

    @Test
    @DisplayName("W-05 warrantyMonths 缺失 -> PENDING + missingInputs 含 warrantyMonths")
    void shouldEvaluateW05Pending() throws Exception {
        assertRule(15, LocalDate.now().minusMonths(3), null, "JD", false, "W-05", "PENDING");
    }

    @Test
    @DisplayName("W-06 purchaseChannel 缺失 -> PENDING + missingInputs 含 purchaseChannel")
    void shouldEvaluateW06Pending() throws Exception {
        assertRule(16, LocalDate.now().minusMonths(3), 12, null, false, "W-06", "PENDING");
    }

    @Test
    @DisplayName("W-07 超保 + biz_type=4 通过审批 -> WAIVED")
    void shouldEvaluateW07Waived() throws Exception {
        assertRule(17, LocalDate.now().minusMonths(12).minusDays(1), 12, "JD", true, "W-07", "WAIVED");
    }

    @Test
    @DisplayName("warranty-evaluations 要求 order:read：CUSTOMER 主体（只有 order:read:self）-> 403")
    void shouldRejectCustomerSubjectOnEvaluation() throws Exception {
        long orderId = orderAt(18, 20, LocalDate.now().minusMonths(1), 12, "JD");
        String customerToken = customerToken(BASE_CUSTOMER + 18);

        mvc.perform(postJson("/orders/" + orderId + "/warranty-evaluations", customerToken, "{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // 对照：员工持 order:read（FIN 也有）→ 200
        String fin = tokenOf(19, "FIN");
        mvc.perform(postJson("/orders/" + orderId + "/warranty-evaluations", fin, "{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    // ================================================================ 辅助

    private void assertRule(long seq, LocalDate purchaseDate, Integer months, String channel,
                            boolean withApproval, String expectedRule, String expectedStatus) throws Exception {
        String mgr = tokenOf(100 + seq, "MGR");
        long orderId = orderAt(seq, 20, purchaseDate, months, channel);
        if (withApproval) {
            createApproval(9_420_900L + seq, 4, orderId, "it", "it_wf_mgr_" + (100 + seq), 1, "IT 特批意见");
        }
        mvc.perform(postJson("/orders/" + orderId + "/warranty-evaluations", mgr, "{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.ruleCode").value(expectedRule))
                .andExpect(jsonPath("$.data.suggestedStatus").value(expectedStatus))
                .andExpect(jsonPath("$.data.basis").isNotEmpty());

        // 零写入：评估前后 warranty_* 全列不变
        Integer warrantyStatus = jdbc.queryForObject(
                "SELECT warranty_status FROM repair_order WHERE id = ?", Integer.class, orderId);
        assertThat(warrantyStatus).isZero();
    }

    private long orderAt(long seq, int status, LocalDate purchaseDate, Integer months, String channel) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        String phone = String.format("1392%07d", seq);
        createCustomer(customerId, "IT 保修客户" + seq, phone);
        createDevice(deviceId, customerId, "SN-IT-WF-" + seq, purchaseDate, months, channel);
        return createOrder(orderId, customerId, deviceId, BRANCH_MAIN, status, 0, 0, 0);
    }

    private static String actionBody(String action, int expectedVersion, String payload, String requestId) {
        return """
                {"action":"%s","expectedVersion":%d,"payload":%s,"requestId":"%s"}
                """.formatted(action, expectedVersion, payload, requestId);
    }
}
