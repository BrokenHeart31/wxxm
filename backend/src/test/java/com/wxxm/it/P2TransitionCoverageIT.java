package com.wxxm.it;

import com.wxxm.service.quote.QuoteSnapshotHasher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;


import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 状态机 **17 条边** 的逐条验收（`T-P215`；`T-P214` 的 17 条边）。
 *
 * <p><b>本类的唯一职责</b>：让"每条边真的被走过、流水四字段真的对、副作用真的对"这三件事
 * 能在一处逐条追溯。不追求把 17 条边写得一样长，而是按每条边自己的业务语义挑断言。
 *
 * <p>历史：本类最初只补了当时"零成功路径"的 8 条（B1~B5、R2、E3/E4）。独立复核
 * （`docs/review/04-t-p215-independent-qa.md` D-1）指出 V1~V6 / R1 / E2 只有分类计数，
 * 无法证明 `from/to` 写对了——若把 `CONFIRM_QUOTE` 的 `from_status` 误写成 20，原有断言
 * 与最终状态仍会全绿。本轮补齐后，**17 条边全部有逐字段流水断言**：
 *
 * <pre>
 * VALID    V1 START_DIAGNOSIS 10→20   V2 SUBMIT_DIAGNOSIS 20→30   V3 CONFIRM_QUOTE 30→40
 *          V4 COMPLETE_REPAIR 40→50   V5 PASS_QC 50→60            V6 DELIVER 60→70
 * RETURN   R1 QC_RETURN 50→40         R2 REQUEST_MORE_DIAGNOSIS 30→20
 * ROLLBACK B1 20→10  B2 30→20  B3 40→30  B4 50→40  B5 60→50
 * EXCEPT   E1 NFF_CLOSE 30→60         E2 REFUSE_REPAIR 30→80
 *          E3 CANCEL_EARLY 10→80      E4 CANCEL_DIAGNOSING 20→80
 * </pre>
 *
 * <p>权限一律用 `ADMIN`（`V9` 全量），把"这条边本身通不通"与"某个角色有没有权限"分开测
 * —— 后者属 `T-P108b` 层 3，见 `P2GateIT`。
 *
 * <p>关于 `E1` 的如实说明：`NffCloseIT#shouldCloseNffWithApprovalAndWriteExceptionLog` 在
 * 本轮之前**已经**断言了 `action/from_status/to_status/event_type/reason/operator` 六字段，
 * 独立复核报告把它误列为"仅分类计数"。本类仍为 E1 固化一条最小复现，目的是让 17 条边在同一
 * 张表里可逐条比对（避免"证据散落在 5 个类、没人能一眼确认 17/17"），不是声称此前零覆盖。
 */
class P2TransitionCoverageIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_900_000L;
    private static final long BASE_CUSTOMER = 9_910_000L;
    private static final long BASE_DEVICE = 9_920_000L;
    private static final long BASE_ORDER = 9_930_000L;
    private static final long BASE_QUOTE = 9_940_000L;
    private static final long BASE_REPORT = 9_950_000L;
    /** 诊断版本夹具（`V2`/`E1` 前置）。 */
    private static final long BASE_DIAG = 9_960_000L;
    /** 质检轮次夹具（`V5`/`R1` 前置）。 */
    private static final long BASE_QC = 9_965_000L;
    /** 交付签名附件夹具（`V6` 前置；`POST /attachments` 未实现，`R43`）。 */
    private static final long BASE_SIGN = 9_970_000L;
    /** NFF 审批夹具（`E1` 前置）。 */
    private static final long BASE_APPROVAL = 9_975_000L;
    /** NFF 故障证据附件夹具（`E1` 前置，`biz_type=1`）。 */
    private static final long BASE_EVIDENCE = 9_968_000L;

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

    /**
     * 断言最后一条流水的**全字段**：四要素 + `operator` + `operated_at` + `request_id`。
     *
     * <p>为什么还要断言后三个：流水是审计证据，只有 `from/to` 对而"谁在什么时候用什么
     * 请求号做的"缺失，等于这条证据不可追责。时间不做固定值断言（会脆），只断言
     * "非空且不早于本次请求发起前 5 秒"，既证明写入时刻真实、又不受时钟精度影响。
     *
     * @param notBefore 请求发起前记录的时刻（容忍 5 秒偏差）
     */
    private void assertLastLogFull(long orderId, int eventType, String action, int from, int to,
                                   String requestId, LocalDateTime notBefore) {
        assertLastLog(orderId, eventType, action, from, to);
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT operator, operated_at, request_id, created_at FROM order_status_log "
                        + "WHERE order_id = ? ORDER BY id DESC LIMIT 1", orderId);
        assertThat(row.get("operator")).as("operator 必须落库").isNotNull();
        assertThat(String.valueOf(row.get("operator"))).as("operator 不得为空串").isNotBlank();
        assertThat(row.get("request_id")).as("request_id 必须与请求一致").isEqualTo(requestId);

        LocalDateTime operatedAt = (LocalDateTime) row.get("operated_at");
        LocalDateTime createdAt = (LocalDateTime) row.get("created_at");
        assertThat(operatedAt).as("operated_at 必须落库").isNotNull();
        assertThat(createdAt).as("created_at 必须落库").isNotNull();
        assertThat(operatedAt).as("operated_at 不得早于请求发起时刻")
                .isAfterOrEqualTo(notBefore.minusSeconds(5));
        assertThat(operatedAt).as("operated_at 不得晚于现在太多")
                .isBeforeOrEqualTo(LocalDateTime.now().plusSeconds(5));
    }

    /**
     * 已发送（`status=2`）且 `snapshot_hash` **可由 `snapshot_json` 复算**的报价版本。
     *
     * <p>`CONFIRM_QUOTE` 会校验"库内 hash == 复算 hash == 客户端提交 hash"三值一致
     * （`OrderActionService#confirmQuote`），所以夹具不能用随机 hash 充数，必须用
     * {@link QuoteSnapshotHasher} 真实计算，否则测的就不是确认边而是防篡改分支。
     *
     * @return 报价版本 id
     */
    private long sentQuote(long seq, long orderId) {
        long id = BASE_QUOTE + seq;
        String snapshotJson = "{\"source\":\"it-transition\"}";
        jdbc.update("""
                INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                                           tax_rate, snapshot_json, snapshot_hash, sent_at, created_by, updated_by)
                VALUES (?, ?, 1, 2, 100.00, 13.00, 113.00, 0.1300, ?, ?, NOW(3), 'it_cs', 'it_cs')
                """, id, orderId, snapshotJson, QuoteSnapshotHasher.hashOf(snapshotJson));
        jdbc.update("UPDATE repair_order SET current_quote_version_id = ? WHERE id = ?", id, orderId);
        return id;
    }

    /** 通过（`result=1`）的质检轮次 + 4 条全 `PASS` 明细（`V5` 前置：无待判定项）。 */
    private long passQcRound(long seq, long orderId) {
        long id = BASE_QC + seq;
        jdbc.update("""
                INSERT INTO qc_check (id, order_id, round_no, result, inspector, checked_at, created_by, updated_by)
                VALUES (?, ?, 1, 1, 'it_qc', NOW(3), 'it', 'it')
                """, id, orderId);
        insertQcItems(id, "PASS");
        return id;
    }

    /** 不合格（`result=2`）的质检轮次 + 1 条 `FAIL` 明细（`R1` 前置：至少 1 条不合格项）。 */
    private long failedQcRound(long seq, long orderId) {
        long id = BASE_QC + seq;
        jdbc.update("""
                INSERT INTO qc_check (id, order_id, round_no, result, inspector, checked_at, remark,
                                      created_by, updated_by)
                VALUES (?, ?, 1, 2, 'it_qc', NOW(3), 'IT 首轮不合格', 'it', 'it')
                """, id, orderId);
        // FUNCTION 单独造一条不合格；其余三项由 insertQcItems 补合格（uk_qci_check_code 不许重复）
        jdbc.update("""
                INSERT INTO qc_item (qc_check_id, check_code, check_name, expected, actual, conclusion, remark,
                                     created_by, updated_by)
                VALUES (?, 'FUNCTION', '功能', '合格', '仍无法开机', 2, '复测失败', 'it', 'it')
                """, id);
        insertQcItems(id, "PASS");
        return id;
    }

    /** 补 4 条必检明细中的合格项（`FUNCTION` 若已由调用方造过则跳过，避免撞 `uk_qci_check_code`）。 */
    private void insertQcItems(long qcId, String conclusion) {
        String[] codes = {"APPEARANCE", "FUNCTION", "BATTERY", "SCREEN"};
        String[] names = {"外观", "功能", "电池", "屏幕"};
        for (int i = 0; i < codes.length; i++) {
            Integer exists = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM qc_item WHERE qc_check_id = ? AND check_code = ?",
                    Integer.class, qcId, codes[i]);
            if (exists != null && exists > 0) {
                continue;
            }
            jdbc.update("""
                    INSERT INTO qc_item (qc_check_id, check_code, check_name, expected, actual, conclusion,
                                         created_by, updated_by)
                    VALUES (?, ?, ?, '合格', '合格', ?, 'it', 'it')
                    """, qcId, codes[i], names[i], "PASS".equals(conclusion) ? 1 : 3);
        }
    }

    /** 交付签名附件（`biz_type=3`，`V6` 前置；上传端点未实现，`R43`）。 */
    private long signatureAttachment(long seq, long orderId) {
        long id = BASE_SIGN + seq;
        jdbc.update("""
                INSERT INTO attachment (id, biz_type, biz_id, file_name, content_type, size_bytes, sha256,
                                        storage_key, uploaded_by, created_by, updated_by)
                VALUES (?, 3, ?, 'it-sign.jpg', 'image/jpeg', 2048, ?, ?, 'it_admin', 'it', 'it')
                """, id, orderId, sha256Of(id), "it/sign/" + id);
        return id;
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

    // ================================================================ V 组：正向六条边
    // 独立复核 D-1：这 6 条此前只有 P2EndToEndIT 的分类计数，无法证明 from/to 写对了。

    @Test
    @DisplayName("V1 10->20：START_DIAGNOSIS，event_type=1，四字段 + operator/时间，报价不动")
    void shouldStartDiagnosisFromReceived() throws Exception {
        String token = adminToken(21);
        long orderId = orderAt(21, 10, 0);
        int versionBefore = versionOf(orderId);
        LocalDateTime notBefore = LocalDateTime.now();

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("START_DIAGNOSIS", versionBefore, "{}", "req-tc-v1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(20));

        assertThat(statusOf(orderId)).isEqualTo(20);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore + 1);
        assertLastLogFull(orderId, 1, "START_DIAGNOSIS", 10, 20, "req-tc-v1", notBefore);
        assertThat(countLogs(orderId)).as("本边只写 1 行流水").isEqualTo(1);
        // V1 无副作用：报价冗余列不得被顺手改动
        assertThat(jdbc.queryForObject("SELECT quote_status FROM repair_order WHERE id = ?", Integer.class, orderId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT current_quote_version_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isNull();
    }

    @Test
    @DisplayName("V2 20->30：SUBMIT_DIAGNOSIS，event_type=1，四字段 + 诊断指针不被改写")
    void shouldSubmitDiagnosisToPendingApproval() throws Exception {
        String token = adminToken(22);
        long orderId = orderAt(22, 20, 0);
        long revisionId = createDiagnosisRevision(BASE_DIAG + 22, orderId, 1, "POWER", 1, true, "it_tech");
        int versionBefore = versionOf(orderId); // 建诊断版本时已 +1，这里取最新值
        LocalDateTime notBefore = LocalDateTime.now();

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("SUBMIT_DIAGNOSIS", versionBefore,
                                "{\"diagnosisRevisionId\":" + revisionId + "}", "req-tc-v2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(30));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore + 1);
        assertLastLogFull(orderId, 1, "SUBMIT_DIAGNOSIS", 20, 30, "req-tc-v2", notBefore);
        // V2 只推进状态：诊断指针仍指向提交的那一版，且只多 1 条流水
        assertThat(jdbc.queryForObject("SELECT current_diagnosis_revision_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isEqualTo(revisionId);
        assertThat(countLogs(orderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("V3 30->40：CONFIRM_QUOTE，event_type=1，四字段 + 报价 3/指针回写 + quote_status=3")
    void shouldConfirmQuoteFromPendingApproval() throws Exception {
        String token = adminToken(23);
        long orderId = orderAt(23, 30, 2);
        long quoteId = sentQuote(23, orderId);
        String hash = jdbc.queryForObject("SELECT snapshot_hash FROM quote_version WHERE id = ?",
                String.class, quoteId);
        int versionBefore = versionOf(orderId);
        LocalDateTime notBefore = LocalDateTime.now();

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("CONFIRM_QUOTE", versionBefore,
                                "{\"quoteVersionId\":" + quoteId + ",\"snapshotHash\":\"" + hash + "\"}",
                                "req-tc-v3")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(40));

        assertThat(statusOf(orderId)).isEqualTo(40);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore + 1);
        assertLastLogFull(orderId, 1, "CONFIRM_QUOTE", 30, 40, "req-tc-v3", notBefore);
        // V3 的实质副作用：报价转 CONFIRMED + 订单冗余列与指针同步（三者必须一起动）
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?", Integer.class, quoteId))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote_version WHERE id = ? AND confirmed_by IS NOT NULL "
                        + "AND confirmed_at IS NOT NULL", Integer.class, quoteId))
                .as("ck_qv_confirmed 要求 confirmed_by/at 同时非空").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT quote_status FROM repair_order WHERE id = ?",
                Integer.class, orderId)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT current_quote_version_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isEqualTo(quoteId);
    }

    @Test
    @DisplayName("V4 40->50：COMPLETE_REPAIR，event_type=1，四字段 + repair_note 落库、不产生耗件")
    void shouldCompleteRepairFromRepairing() throws Exception {
        String token = adminToken(24);
        long orderId = orderAt(24, 40, 3);
        int versionBefore = versionOf(orderId);
        LocalDateTime notBefore = LocalDateTime.now();

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("COMPLETE_REPAIR", versionBefore,
                                "{\"repairNote\":\"IT 更换充电排线后复测正常\"}", "req-tc-v4")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(50));

        assertThat(statusOf(orderId)).isEqualTo(50);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore + 1);
        assertLastLogFull(orderId, 1, "COMPLETE_REPAIR", 40, 50, "req-tc-v4", notBefore);
        assertThat(jdbc.queryForObject("SELECT repair_note FROM repair_order WHERE id = ?",
                String.class, orderId)).isEqualTo("IT 更换充电排线后复测正常");
        // V4 只读台账判前置，自己不得写配件流水
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ?",
                Long.class, orderId)).isZero();
    }

    @Test
    @DisplayName("V5 50->60：PASS_QC，event_type=1，四字段 + 质检轮次不被改写")
    void shouldPassQcFromQcPending() throws Exception {
        String token = adminToken(25);
        long orderId = orderAt(25, 50, 3);
        long qcId = passQcRound(25, orderId);
        int versionBefore = versionOf(orderId);
        LocalDateTime notBefore = LocalDateTime.now();

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("PASS_QC", versionBefore, "{\"qcCheckId\":" + qcId + "}", "req-tc-v5")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(60));

        assertThat(statusOf(orderId)).isEqualTo(60);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore + 1);
        assertLastLogFull(orderId, 1, "PASS_QC", 50, 60, "req-tc-v5", notBefore);
        // V5 是"读质检结论后推进状态"，不得反过来改质检行
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, qcId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qc_item WHERE qc_check_id = ?",
                Long.class, qcId)).isEqualTo(4);
    }

    @Test
    @DisplayName("V6 60->70：DELIVER，event_type=1，四字段 + 六列一次写完 + 质保期 + 报告草稿")
    void shouldDeliverFromReady() throws Exception {
        String token = adminToken(26);
        long orderId = orderAt(26, 60, 3);
        long signId = signatureAttachment(26, orderId);
        int versionBefore = versionOf(orderId);
        LocalDateTime notBefore = LocalDateTime.now();

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(), """
                        {"action":"DELIVER","expectedVersion":%d,"payload":{
                           "receiverName":"IT 过渡签收","receiverPhone":"13900002222",
                           "signatureAttachmentId":%d,"paidAmount":"0.00"},
                         "requestId":"req-tc-v6"}
                        """.formatted(versionBefore, signId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(70));

        assertThat(statusOf(orderId)).isEqualTo(70);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore + 1);
        assertLastLogFull(orderId, 1, "DELIVER", 60, 70, "req-tc-v6", notBefore);

        // ck_ro_delivered / ck_ro_warranty_end：六列必须同一条 UPDATE 写完
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT delivered_at, receiver_name, receiver_phone, paid_amount,
                       warranty_months, warranty_end_at, current_report_version_id
                  FROM repair_order WHERE id = ?
                """, orderId);
        assertThat(row.get("delivered_at")).isNotNull();
        assertThat(row.get("receiver_name")).isEqualTo("IT 过渡签收");
        assertThat(row.get("receiver_phone")).isEqualTo("13900002222");
        assertThat(row.get("warranty_months")).isEqualTo(3);

        LocalDateTime deliveredAt = (LocalDateTime) row.get("delivered_at");
        LocalDate warrantyEndAt = jdbc.queryForObject(
                "SELECT warranty_end_at FROM repair_order WHERE id = ?", LocalDate.class, orderId);
        assertThat(warrantyEndAt)
                .as("质保到期 = 交付日 + 3 日历月（ADR-0055）")
                .isEqualTo(deliveredAt.toLocalDate().plusMonths(3));

        // 交付副作用：同事务生成 1 个报告草稿并回写指针
        Long reportId = (Long) row.get("current_report_version_id");
        assertThat(reportId).as("交付必须生成报告草稿").isNotNull();
        assertThat(jdbc.queryForObject("SELECT status FROM report_version WHERE id = ?", Integer.class, reportId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_version WHERE order_id = ?",
                Long.class, orderId)).isEqualTo(1);
    }

    // ================================================================ R1 / E2：此前只有分类计数的两条

    @Test
    @DisplayName("R1 50->40：QC_RETURN，event_type=2，四字段 + 质检轮次与结论均不被改写")
    void shouldQcReturnFromQcPending() throws Exception {
        String token = adminToken(27);
        long orderId = orderAt(27, 50, 3);
        long qcId = failedQcRound(27, orderId);
        int versionBefore = versionOf(orderId);
        LocalDateTime notBefore = LocalDateTime.now();

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("QC_RETURN", versionBefore,
                                "{\"qcCheckId\":" + qcId + ",\"reason\":\"功能项不合格，退回重修\"}",
                                "req-tc-r1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(40));

        assertThat(statusOf(orderId)).isEqualTo(40);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore + 1);
        assertLastLogFull(orderId, 2, "QC_RETURN", 50, 40, "req-tc-r1", notBefore);
        // 退回是"事实记录"，不是"撤销质检"：轮次与不合格明细必须原样保留
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, qcId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM qc_item WHERE qc_check_id = ? AND conclusion = 2", Long.class, qcId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("E2 30->80：REFUSE_REPAIR，event_type=4，四字段 + 检测费 50.00 + 报价作废(3)")
    void shouldRefuseRepairFromPendingApproval() throws Exception {
        String token = adminToken(29);
        long orderId = orderAt(29, 30, 2);
        long quoteId = sentQuote(29, orderId);
        int versionBefore = versionOf(orderId);
        LocalDateTime notBefore = LocalDateTime.now();

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        actionBody("REFUSE_REPAIR", versionBefore,
                                "{\"reason\":\"客户决定不修\",\"cancelReasonCode\":1}", "req-tc-e2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(80));

        assertThat(statusOf(orderId)).isEqualTo(80);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore + 1);
        assertLastLogFull(orderId, 4, "REFUSE_REPAIR", 30, 80, "req-tc-e2", notBefore);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT inspection_fee, cancel_reason_code, quote_status, current_quote_version_id "
                        + "FROM repair_order WHERE id = ?", orderId);
        assertThat((java.math.BigDecimal) row.get("inspection_fee"))
                .as("检测费是服务端常量，不接受客户端定价").isEqualByComparingTo("50.00");
        assertThat(row.get("cancel_reason_code")).isEqualTo(1);
        assertThat(row.get("quote_status")).isEqualTo(0);
        assertThat(row.get("current_quote_version_id")).isNull();
        // 报价按 void_reason=3（订单取消）作废，不是 1/2/4/5
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?", Integer.class, quoteId))
                .isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT void_reason FROM quote_version WHERE id = ?",
                Integer.class, quoteId)).isEqualTo(3);
    }

    @Test
    @DisplayName("E1 30->60：NFF_CLOSE，event_type=4，四字段 + nff=1 + 报价指针清空（六前置齐备）")
    void shouldNffCloseFromPendingApproval() throws Exception {
        String token = adminToken(28);
        long orderId = orderAt(28, 30, 0);
        long revisionId = createDiagnosisRevision(BASE_DIAG + 28, orderId, 1, "NFF-TC", 2, false, "it_tech");
        createEvidence(BASE_EVIDENCE + 28, revisionId, "it_tech");
        long approvalId = createApproval(BASE_APPROVAL + 28, 1, orderId, "it_tech", "it_mgr", 1, "IT NFF 审批");
        int versionBefore = versionOf(orderId);
        LocalDateTime notBefore = LocalDateTime.now();

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(), """
                        {"action":"NFF_CLOSE","expectedVersion":%d,
                         "payload":{"diagnosisRevisionId":%d,"approvalId":%d},
                         "requestId":"req-tc-e1"}
                        """.formatted(versionBefore, revisionId, approvalId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(60));

        assertThat(statusOf(orderId)).isEqualTo(60);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore + 1);
        assertLastLogFull(orderId, 4, "NFF_CLOSE", 30, 60, "req-tc-e1", notBefore);

        assertThat(jdbc.queryForObject("SELECT nff FROM repair_order WHERE id = ?", Integer.class, orderId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT current_quote_version_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isNull();
        // NFF 免费：检测费必须保持 0（ADR-0034），且不产生质检/配件/报告记录
        assertThat(jdbc.queryForObject("SELECT inspection_fee FROM repair_order WHERE id = ?",
                java.math.BigDecimal.class, orderId)).isEqualByComparingTo("0.00");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qc_check WHERE order_id = ?",
                Long.class, orderId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_version WHERE order_id = ?",
                Long.class, orderId)).isZero();
    }
}
