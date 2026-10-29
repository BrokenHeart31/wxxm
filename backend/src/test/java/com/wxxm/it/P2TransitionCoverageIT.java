package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;


import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 状态机**零覆盖边**的补测（`T-P215` 第一组缺口；`T-P214` 的 17 条边中此前无成功路径的 8 条）。
 *
 * <p>为什么单独立类：`OrderActionIT` 只证明"非法边被拒"，`P2EndToEndIT` 只走主链路
 * （V1~V6 + R1）。**B1~B5（`ROLLBACK_STEP` 五条）、R2（`REQUEST_MORE_DIAGNOSIS`）、
 * E3/E4（早期/诊断期撤单）此前没有任何一条成功路径用例** —— 也就是说"回退会把旧报价作废、
 * 撤单会写取消原因"这些副作用从未被验证过。本类逐条补齐，并逐条断言流水四字段
 * （`event_type` / `action` / `from_status` / `to_status`），而不是只看最终状态。
 *
 * <p>权限一律用 `ADMIN`（`V9` 全量），把"这条边本身通不通"与"某个角色有没有权限"分开测
 * —— 后者属 `T-P108b` 层 3，见 `P2GateIT`。
 *
 * <p>边界（如实记录）：V1~V6 / R1 / E1 / E2 这 9 条边的流水证据来自既有专项 IT
 * （`P2EndToEndIT` 的分类计数 + 末条 `action`、`NffCloseIT`、`QuoteFlowIT`、`QcRoundIT`），
 * **不是**逐边断言 `from/to` 文本；逐边映射见门禁报告 §4。
 */
class P2TransitionCoverageIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_900_000L;
    private static final long BASE_CUSTOMER = 9_910_000L;
    private static final long BASE_DEVICE = 9_920_000L;
    private static final long BASE_ORDER = 9_930_000L;
    private static final long BASE_QUOTE = 9_940_000L;
    private static final long BASE_REPORT = 9_950_000L;

    private String adminToken(long seq) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_tc_admin_" + seq;
        createUser(userId, username, BRANCH_MAIN, "ADMIN");
        return login(username);
    }

    private long orderAt(long seq, int status, int quoteStatus) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 边覆盖客户" + seq, String.format("1396%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-TC-" + seq, null, 12, "JD");
        return createOrder(orderId, customerId, deviceId, BRANCH_MAIN, status, 0, 1, quoteStatus);
    }

    /** 草稿报价（`status=1`，无 confirmed 列）。 */
    private long draftQuote(long seq, long orderId) {
        long id = BASE_QUOTE + seq;
        jdbc.update("""
                INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                                           tax_rate, snapshot_json, snapshot_hash, created_by, updated_by)
                VALUES (?, ?, 1, 1, 100.00, 13.00, 113.00, 0.1300, '{}', ?, 'it', 'it')
                """, id, orderId, "c".repeat(64));
        jdbc.update("UPDATE repair_order SET current_quote_version_id = ? WHERE id = ?", id, orderId);
        return id;
    }

    /** 已确认报价（`status=3`，`ck_qv_confirmed` 要求 `confirmed_by/at` 同时非空）。 */
    private long confirmedQuote(long seq, long orderId) {
        long id = BASE_QUOTE + seq;
        jdbc.update("""
                INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                                           tax_rate, snapshot_json, snapshot_hash, confirmed_by, confirmed_at,
                                           created_by, updated_by)
                VALUES (?, ?, 1, 3, 100.00, 13.00, 113.00, 0.1300, '{}', ?, 'it_cs', NOW(3), 'it_cs', 'it_cs')
                """, id, orderId, "d".repeat(64));
        jdbc.update("UPDATE repair_order SET current_quote_version_id = ? WHERE id = ?", id, orderId);
        return id;
    }

    /** 报告草稿（`status=1`）。 */
    private long reportDraft(long seq, long orderId) {
        long id = BASE_REPORT + seq;
        String reportNo = String.format("WG%014d", id);
        jdbc.update("""
                INSERT INTO report_version (id, report_no, order_id, version_no, status, template_code,
                                            template_version, snapshot_json, content_hash, generated_by, generated_at,
                                            created_by, updated_by)
                VALUES (?, ?, ?, 1, 1, 'NORMAL', 'v1', '{"k":"v"}', ?, 'it', NOW(3), 'it', 'it')
                """, id, reportNo, orderId, "e".repeat(64));
        return id;
    }

    private static String actionBody(String action, int expectedVersion, String payload, String requestId) {
        return """
                {"action":"%s","expectedVersion":%d,"payload":%s,"requestId":"%s"}
                """.formatted(action, expectedVersion, payload, requestId);
    }

    /** 断言最后一条流水的四字段（`event_type` 由动作码单键决定，`from/to` 必须是这条边）。 */
    private void assertLastLog(long orderId, int eventType, String action, int from, int to) {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT event_type, action, from_status, to_status FROM order_status_log "
                        + "WHERE order_id = ? ORDER BY id DESC LIMIT 1", orderId);
        assertThat(((Number) row.get("event_type")).intValue()).as("event_type").isEqualTo(eventType);
        assertThat(row.get("action")).as("action").isEqualTo(action);
        assertThat(((Number) row.get("from_status")).intValue()).as("from_status").isEqualTo(from);
        assertThat(((Number) row.get("to_status")).intValue()).as("to_status").isEqualTo(to);
    }

    // ================================================================ B 组：回退五条边

    @Test
    @DisplayName("B1 20->10：ROLLBACK_STEP，event_type=3，无副作用")
    void shouldRollbackFromDiagnosingToReceived() throws Exception {
        String token = adminToken(1);
        long orderId = orderAt(1, 20, 2);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("ROLLBACK_STEP", versionOf(orderId),
                                "{\"reason\":\"接错单，退回受理台\"}", "req-tc-b1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        assertThat(statusOf(orderId)).isEqualTo(10);
        assertLastLog(orderId, 3, "ROLLBACK_STEP", 20, 10);
    }

    @Test
    @DisplayName("B2 30->20：草稿报价作废（void_reason=1）+ 清指针 + quote_status 归 0")
    void shouldRollbackFromPendingApprovalVoidingDraftQuote() throws Exception {
        String token = adminToken(2);
        long orderId = orderAt(2, 30, 2);
        long quoteId = draftQuote(2, orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("ROLLBACK_STEP", versionOf(orderId),
                                "{\"reason\":\"诊断要重做\"}", "req-tc-b2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(statusOf(orderId)).isEqualTo(20);
        assertLastLog(orderId, 3, "ROLLBACK_STEP", 30, 20);
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?", Integer.class, quoteId))
                .isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT void_reason FROM quote_version WHERE id = ?", Integer.class, quoteId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT quote_status FROM repair_order WHERE id = ?",
                Integer.class, orderId)).isZero();
        assertThat(jdbc.queryForObject("SELECT current_quote_version_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isNull();
    }

    @Test
    @DisplayName("B3 40->30：已确认报价作废（void_reason=4）+ quote_status 归 1；无耗件不需二次确认")
    void shouldRollbackFromRepairingVoidingConfirmedQuote() throws Exception {
        String token = adminToken(3);
        long orderId = orderAt(3, 40, 3);
        long quoteId = confirmedQuote(3, orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("ROLLBACK_STEP", versionOf(orderId),
                                "{\"reason\":\"客户要求换方案\"}", "req-tc-b3")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertLastLog(orderId, 3, "ROLLBACK_STEP", 40, 30);
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?", Integer.class, quoteId))
                .isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT void_reason FROM quote_version WHERE id = ?", Integer.class, quoteId))
                .isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT quote_status FROM repair_order WHERE id = ?",
                Integer.class, orderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("B3 已耗件且 secondConfirm=false -> 200 + 4108（全仓唯一二次确认点）；状态不变")
    void shouldRequireSecondConfirmWhenRollbackAfterConsumption() throws Exception {
        String token = adminToken(4);
        long orderId = orderAt(4, 40, 3);
        confirmedQuote(4, orderId);
        // 夹具：一条已消耗记录（等价于此前一次合法 CONSUME 的结果）
        jdbc.update("""
                INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty,
                                        unit_price_snapshot, created_by, updated_by)
                VALUES (?, 1, ?, 2.00, 2.00, 0.00, 100.00, 'it', 'it')
                """, orderId, BRANCH_MAIN);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("ROLLBACK_STEP", versionOf(orderId),
                                "{\"reason\":\"已换件后想退回\"}", "req-tc-b3x")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4108));
        assertThat(statusOf(orderId)).isEqualTo(40);
    }

    @Test
    @DisplayName("B4 50->40：保留质检轮次，质检结果不被改写")
    void shouldRollbackFromQcPendingKeepingQcRound() throws Exception {
        String token = adminToken(5);
        long orderId = orderAt(5, 50, 3);
        jdbc.update("""
                INSERT INTO qc_check (order_id, round_no, result, inspector, checked_at, created_by, updated_by)
                VALUES (?, 1, 2, 'it_qc', NOW(3), 'it', 'it')
                """, orderId);
        Long qcId = jdbc.queryForObject("SELECT MAX(id) FROM qc_check WHERE order_id = ?", Long.class, orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("ROLLBACK_STEP", versionOf(orderId),
                                "{\"reason\":\"再修一次\"}", "req-tc-b4")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(statusOf(orderId)).isEqualTo(40);
        assertLastLog(orderId, 3, "ROLLBACK_STEP", 50, 40);
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, qcId))
                .as("回退不得改写已提交的质检结论").isEqualTo(2);
    }

    @Test
    @DisplayName("B5 60->50：本单报告草稿作废（status 1->3）")
    void shouldRollbackFromReadyVoidingReportDraft() throws Exception {
        String token = adminToken(6);
        long orderId = orderAt(6, 60, 3);
        long reportId = reportDraft(6, orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("ROLLBACK_STEP", versionOf(orderId),
                                "{\"reason\":\"质检要重做\"}", "req-tc-b5")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(statusOf(orderId)).isEqualTo(50);
        assertLastLog(orderId, 3, "ROLLBACK_STEP", 60, 50);
        assertThat(jdbc.queryForObject("SELECT status FROM report_version WHERE id = ?", Integer.class, reportId))
                .isEqualTo(3);
    }

    // ================================================================ R2：要求补充诊断

    @Test
    @DisplayName("R2 30->20：REQUEST_MORE_DIAGNOSIS，event_type=2（退回），报价不动")
    void shouldRequestMoreDiagnosisBackToDiagnosing() throws Exception {
        String token = adminToken(7);
        long orderId = orderAt(7, 30, 2);
        long quoteId = draftQuote(7, orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("REQUEST_MORE_DIAGNOSIS", versionOf(orderId),
                                "{\"reason\":\"故障现象描述不完整，补充拆机检查\"}", "req-tc-r2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(statusOf(orderId)).isEqualTo(20);
        assertLastLog(orderId, 2, "REQUEST_MORE_DIAGNOSIS", 30, 20);
        // R2 的语义是"退回补充诊断"，不是"作废报价"：草稿仍可继续改
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?", Integer.class, quoteId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("R2 已确认报价（quote_status=3）-> 200 + 4103，不得回到诊断")
    void shouldRejectRequestMoreDiagnosisWhenQuoteConfirmed() throws Exception {
        String token = adminToken(8);
        long orderId = orderAt(8, 30, 3);
        confirmedQuote(8, orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("REQUEST_MORE_DIAGNOSIS", versionOf(orderId),
                                "{\"reason\":\"想再诊断\"}", "req-tc-r2x")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));
        assertThat(statusOf(orderId)).isEqualTo(30);
    }

    // ================================================================ E3 / E4：撤单

    @Test
    @DisplayName("E3 10->80：CANCEL_EARLY，event_type=4，取消原因落库")
    void shouldCancelEarlyFromReceived() throws Exception {
        String token = adminToken(9);
        long orderId = orderAt(9, 10, 0);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("CANCEL_EARLY", versionOf(orderId),
                                "{\"reason\":\"客户当场放弃维修\",\"cancelReasonCode\":2,"
                                        + "\"secondConfirm\":true}", "req-tc-e3")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(statusOf(orderId)).isEqualTo(80);
        assertLastLog(orderId, 4, "CANCEL_EARLY", 10, 80);
        assertThat(jdbc.queryForObject("SELECT cancel_reason_code FROM repair_order WHERE id = ?",
                Integer.class, orderId)).isEqualTo(2);
    }

    @Test
    @DisplayName("E4 20->80：CANCEL_DIAGNOSING，event_type=4，草稿报价一并作废")
    void shouldCancelDuringDiagnosing() throws Exception {
        String token = adminToken(10);
        long orderId = orderAt(10, 20, 2);
        long quoteId = draftQuote(10, orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("CANCEL_DIAGNOSING", versionOf(orderId),
                                "{\"reason\":\"客户改送官方售后\",\"cancelReasonCode\":3}", "req-tc-e4")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(statusOf(orderId)).isEqualTo(80);
        assertLastLog(orderId, 4, "CANCEL_DIAGNOSING", 20, 80);
        assertThat(jdbc.queryForObject("SELECT cancel_reason_code FROM repair_order WHERE id = ?",
                Integer.class, orderId)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?", Integer.class, quoteId))
                .as("撤单时草稿报价必须作废，不能留在活跃态").isEqualTo(5);
    }

    @Test
    @DisplayName("E3 缺 secondConfirm=true -> 400（早期撤单要求二次确认）")
    void shouldRejectCancelEarlyWithoutSecondConfirm() throws Exception {
        String token = adminToken(12);
        long orderId = orderAt(12, 10, 0);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("CANCEL_EARLY", versionOf(orderId),
                                "{\"reason\":\"未二次确认\",\"cancelReasonCode\":2}", "req-tc-e3y")))
                .andExpect(status().isBadRequest());
        assertThat(statusOf(orderId)).isEqualTo(10);
    }

    @Test
    @DisplayName("撤单缺 cancelReasonCode -> 400（参数类，不是业务码）")
    void shouldRejectCancelWithoutReasonCode() throws Exception {
        String token = adminToken(11);
        long orderId = orderAt(11, 10, 0);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("CANCEL_EARLY", versionOf(orderId),
                                "{\"reason\":\"缺取消原因码\"}", "req-tc-e3x")))
                .andExpect(status().isBadRequest());
        assertThat(statusOf(orderId)).isEqualTo(10);
    }
}
