package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 报价最小闭环的接口级验收（`T-P203`；契约 `docs/api/endpoints-quote-part.md §1`~`§4`、
 * `endpoints-order.md §12` 的 `CONFIRM_QUOTE` / `REFUSE_REPAIR`）。
 *
 * <p>五个断言点：
 * <ol>
 *   <li>建报价 → 发送 → `CONFIRM_QUOTE` 到 `S40`，四元组 = `40 / 3 / 3 / =vid`（`api-spec §6.3`），
 *       且 `confirmed_by` / `confirmed_at` 由**同一条 UPDATE** 写入；</li>
 *   <li>`snapshotHash` 不一致 → `200` + `4105`（业务前置，不是 400）；</li>
 *   <li>`expectedVersion` 过期 → `409` + `4106`；</li>
 *   <li>`REFUSE_REPAIR` → `S80` + `inspection_fee=50.00` + `event_type=4` 流水；</li>
 *   <li>客户端自带 `inspectionFee` → `400`（检测费是服务端常量，不得由调用方定价）。</li>
 * </ol>
 */
class QuoteFlowIT extends AbstractOrderItSupport {

    private static final long BASE_CUSTOMER = 9_430_200L;
    private static final long BASE_DEVICE = 9_430_300L;
    private static final long BASE_ORDER = 9_430_400L;

    private String tokenOf(long userSeq, String role) throws Exception {
        long userId = 9_430_000L + userSeq;
        String username = "it_qf_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + userSeq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    private long orderAt(long seq, int status, int warrantyStatus, int quoteStatus) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 报价客户" + seq, String.format("1393%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-QF-" + seq, java.time.LocalDate.now().minusMonths(3), 12, "JD");
        return createOrder(orderId, customerId, deviceId, BRANCH_MAIN, status, 0, warrantyStatus, quoteStatus);
    }

    private static String quoteBody(int expectedVersion, String requestId) {
        return """
                {
                  "items": [{"itemType": 1, "name": "IT 工时", "unit": "小时",
                             "unitPrice": "100.00", "qty": "1.00"}],
                  "taxRate": 0.13,
                  "expectedVersion": %d,
                  "requestId": "%s"
                }
                """.formatted(expectedVersion, requestId);
    }

    private static String actionBody(String action, int expectedVersion, String payload, String requestId) {
        return """
                {"action":"%s","expectedVersion":%d,"payload":%s,"requestId":"%s"}
                """.formatted(action, expectedVersion, payload, requestId);
    }

    @Test
    @DisplayName("建报价 -> 发送 -> CONFIRM_QUOTE 到 S40：四元组 40/3/3/=vid，confirmed_by/at 同一条 UPDATE 写入")
    void shouldCreateSendAndConfirmQuote() throws Exception {
        String cs = tokenOf(1, "CS");
        long orderId = orderAt(1, 30, 2, 0);
        // 造一条诊断版本，让快照里的 diagnosisRevisionNo 有真值（不是猜的）
        createDiagnosisRevision(9_430_500L, orderId, 1, "POWER", 1, true, "it_qf_tech_1");
        int version = versionOf(orderId);

        MvcResult created = mvc.perform(postJson("/orders/" + orderId + "/quotes", cs, newIdemKey(),
                        quoteBody(version, "req-qf-000001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.versionNo").value(1))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.amountNet").value("100.00"))
                .andExpect(jsonPath("$.data.taxAmount").value("13.00"))
                .andExpect(jsonPath("$.data.amountGross").value("113.00"))
                .andReturn();
        Number versionIdNum = body(created, "$.data.versionId");
        long versionId = versionIdNum.longValue();
        String snapshotHash = body(created, "$.data.snapshotHash");
        assertThat(snapshotHash).hasSize(64);
        assertThat(snapshotHash).matches("[0-9a-f]{64}");

        // quote_status=1 + 指针指向新版本
        Integer quoteStatus = jdbc.queryForObject(
                "SELECT quote_status FROM repair_order WHERE id = ?", Integer.class, orderId);
        Long pointer = jdbc.queryForObject(
                "SELECT current_quote_version_id FROM repair_order WHERE id = ?", Long.class, orderId);
        assertThat(quoteStatus).isEqualTo(1);
        assertThat(pointer).isEqualTo(versionId);

        // 发送
        int versionAfterCreate = versionOf(orderId);
        mvc.perform(postJson("/orders/" + orderId + "/quotes/" + versionId + "/send", cs, newIdemKey(),
                        "{\"expectedVersion\":" + versionAfterCreate + ",\"requestId\":\"req-qf-000002\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("SENT"))
                .andExpect(jsonPath("$.data.quoteStatusCode").value(2));
        Integer quoteStatusAfterSend = jdbc.queryForObject(
                "SELECT quote_status FROM repair_order WHERE id = ?", Integer.class, orderId);
        assertThat(quoteStatusAfterSend).isEqualTo(2);

        // 确认 -> S40
        String payload = "{\"quoteVersionId\":" + versionId + ",\"snapshotHash\":\"" + snapshotHash + "\"}";
        int versionBeforeConfirm = versionOf(orderId);
        mvc.perform(postJson("/orders/" + orderId + "/actions", cs, newIdemKey(),
                        actionBody("CONFIRM_QUOTE", versionBeforeConfirm, payload, "req-qf-000003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(40))
                .andExpect(jsonPath("$.data.statusLabel").value("REPAIRING"));

        // 四元组：status=40 / quote_status=3 / quote_version.status=3 / pointer=vid
        assertThat(statusOf(orderId)).isEqualTo(40);
        Integer qs = jdbc.queryForObject("SELECT quote_status FROM repair_order WHERE id = ?",
                Integer.class, orderId);
        Long ptr = jdbc.queryForObject("SELECT current_quote_version_id FROM repair_order WHERE id = ?",
                Long.class, orderId);
        Integer versionStatus = jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?",
                Integer.class, versionId);
        assertThat(qs).isEqualTo(3);
        assertThat(ptr).isEqualTo(versionId);
        assertThat(versionStatus).isEqualTo(3);
        // ck_qv_confirmed：同一条 UPDATE 必须把 confirmed_by / confirmed_at 一起写进去
        String confirmedBy = jdbc.queryForObject("SELECT confirmed_by FROM quote_version WHERE id = ?",
                String.class, versionId);
        java.time.LocalDateTime confirmedAt = jdbc.queryForObject(
                "SELECT confirmed_at FROM quote_version WHERE id = ?", java.time.LocalDateTime.class, versionId);
        assertThat(confirmedBy).isNotBlank();
        assertThat(confirmedAt).isNotNull();
        // 流水：CONFIRM_QUOTE 是 event_type=1
        assertThat(countLogsByEventType(orderId, 1)).isEqualTo(1);
    }

    @Test
    @DisplayName("CONFIRM_QUOTE 的 snapshotHash 不一致 -> 200 + 4105，订单留在 S30")
    void shouldRejectConfirmWhenSnapshotHashMismatch() throws Exception {
        String cs = tokenOf(2, "CS");
        long orderId = orderAt(2, 30, 2, 0);
        int version = versionOf(orderId);

        MvcResult created = mvc.perform(postJson("/orders/" + orderId + "/quotes", cs, newIdemKey(),
                        quoteBody(version, "req-qf-000011")))
                .andExpect(status().isOk())
                .andReturn();
        long versionId = ((Number) body(created, "$.data.versionId")).longValue();

        int versionAfterCreate = versionOf(orderId);
        mvc.perform(postJson("/orders/" + orderId + "/quotes/" + versionId + "/send", cs, newIdemKey(),
                        "{\"expectedVersion\":" + versionAfterCreate + ",\"requestId\":\"req-qf-000012\"}"))
                .andExpect(status().isOk());

        String tampered = "0".repeat(64);
        String payload = "{\"quoteVersionId\":" + versionId + ",\"snapshotHash\":\"" + tampered + "\"}";
        int versionBeforeConfirm = versionOf(orderId);
        mvc.perform(postJson("/orders/" + orderId + "/actions", cs, newIdemKey(),
                        actionBody("CONFIRM_QUOTE", versionBeforeConfirm, payload, "req-qf-000013")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4105));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogsByEventType(orderId, 1)).isZero();
    }

    @Test
    @DisplayName("CONFIRM_QUOTE 用过期 expectedVersion -> 409 + 4106，订单留在 S30")
    void shouldRejectConfirmWithStaleExpectedVersion() throws Exception {
        String cs = tokenOf(3, "CS");
        long orderId = orderAt(3, 30, 2, 0);
        int version = versionOf(orderId);

        MvcResult created = mvc.perform(postJson("/orders/" + orderId + "/quotes", cs, newIdemKey(),
                        quoteBody(version, "req-qf-000021")))
                .andExpect(status().isOk())
                .andReturn();
        long versionId = ((Number) body(created, "$.data.versionId")).longValue();
        String hash = body(created, "$.data.snapshotHash");

        int versionAfterCreate = versionOf(orderId);
        mvc.perform(postJson("/orders/" + orderId + "/quotes/" + versionId + "/send", cs, newIdemKey(),
                        "{\"expectedVersion\":" + versionAfterCreate + ",\"requestId\":\"req-qf-000022\"}"))
                .andExpect(status().isOk());

        String payload = "{\"quoteVersionId\":" + versionId + ",\"snapshotHash\":\"" + hash + "\"}";
        mvc.perform(postJson("/orders/" + orderId + "/actions", cs, newIdemKey(),
                        actionBody("CONFIRM_QUOTE", 0, payload, "req-qf-000023")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(4106))
                .andExpect(jsonPath("$.data.currentVersion").isNumber());

        assertThat(statusOf(orderId)).isEqualTo(30);
    }

    @Test
    @DisplayName("REFUSE_REPAIR -> S80 + inspection_fee=50.00 + 流水 event_type=4 + cancel_reason_code")
    void shouldRefuseRepairWritingInspectionFeeAndExceptionLog() throws Exception {
        String cs = tokenOf(4, "CS");
        long orderId = orderAt(4, 30, 2, 0);
        int version = versionOf(orderId);

        String payload = "{\"reason\":\"客户放弃维修\",\"cancelReasonCode\":3}";
        mvc.perform(postJson("/orders/" + orderId + "/actions", cs, newIdemKey(),
                        actionBody("REFUSE_REPAIR", version, payload, "req-qf-000031")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(80))
                .andExpect(jsonPath("$.data.effects.inspectionFee").value("50.00"));

        assertThat(statusOf(orderId)).isEqualTo(80);
        java.math.BigDecimal fee = jdbc.queryForObject(
                "SELECT inspection_fee FROM repair_order WHERE id = ?", java.math.BigDecimal.class, orderId);
        Integer cancelCode = jdbc.queryForObject(
                "SELECT cancel_reason_code FROM repair_order WHERE id = ?", Integer.class, orderId);
        assertThat(fee).isEqualByComparingTo("50.00");
        assertThat(cancelCode).isEqualTo(3);
        // 拒修是 EXCEPTION 表（E2）-> event_type=4
        assertThat(countLogsByEventType(orderId, 4)).isEqualTo(1);
        String action = jdbc.queryForObject(
                "SELECT action FROM order_status_log WHERE order_id = ? AND event_type = 4", String.class, orderId);
        assertThat(action).isEqualTo("REFUSE_REPAIR");
    }

    @Test
    @DisplayName("REFUSE_REPAIR 的 payload 带 inspectionFee -> 400（检测费是服务端常量，不得客户端定价）")
    void shouldRejectClientSuppliedInspectionFee() throws Exception {
        String cs = tokenOf(5, "CS");
        long orderId = orderAt(5, 30, 2, 0);
        int version = versionOf(orderId);

        String payload = "{\"reason\":\"客户放弃维修\",\"cancelReasonCode\":3,\"inspectionFee\":\"0.00\"}";
        mvc.perform(postJson("/orders/" + orderId + "/actions", cs, newIdemKey(),
                        actionBody("REFUSE_REPAIR", version, payload, "req-qf-000041")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("保修 PENDING 时建报价 -> 200 + 4103（保修未定不得报价）")
    void shouldRejectQuoteWhenWarrantyPending() throws Exception {
        String cs = tokenOf(6, "CS");
        long orderId = orderAt(6, 30, 0, 0);
        int version = versionOf(orderId);

        mvc.perform(postJson("/orders/" + orderId + "/quotes", cs, newIdemKey(),
                        quoteBody(version, "req-qf-000051")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));

        Long versions = jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote_version WHERE order_id = ?", Long.class, orderId);
        assertThat(versions).isZero();
    }

    @Test
    @DisplayName("CONFIRM_QUOTE 打在 DRAFT 报价上 -> 200 + 4105（未发送不可确认）")
    void shouldRejectConfirmDraftQuote() throws Exception {
        String cs = tokenOf(7, "CS");
        long orderId = orderAt(7, 30, 2, 0);
        int version = versionOf(orderId);

        MvcResult created = mvc.perform(postJson("/orders/" + orderId + "/quotes", cs, newIdemKey(),
                        quoteBody(version, "req-qf-000061")))
                .andExpect(status().isOk())
                .andReturn();
        long versionId = ((Number) body(created, "$.data.versionId")).longValue();
        String hash = body(created, "$.data.snapshotHash");

        String payload = "{\"quoteVersionId\":" + versionId + ",\"snapshotHash\":\"" + hash + "\"}";
        int versionBeforeConfirm = versionOf(orderId);
        mvc.perform(postJson("/orders/" + orderId + "/actions", cs, newIdemKey(),
                        actionBody("CONFIRM_QUOTE", versionBeforeConfirm, payload, "req-qf-000062")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4105));

        assertThat(statusOf(orderId)).isEqualTo(30);
    }
}
