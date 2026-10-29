package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * `NFF_CLOSE`（`E1`，`30 → 60`）的接口级验收（`T-P214` / `T-P202`）。
 *
 * <p>**为什么单独一个类**：NFF 是"异常结案"路径——不收费、不质检、不生成维修记录，却直接把单子推到
 * `S60` 待交付。它一旦误判，等于把"没修好"洗成"可交付"。审计（`docs/review/02-p2-checkpoint-independent-audit.md`
 * A-01）指出此前只有一条 `403` 反例，六条业务前置**零覆盖**，故本类逐条补齐。
 *
 * <p><b>前置条件与错误码的权威来源</b>（不照抄旧报告）：
 * <ol>
 *   <li>`docs/api/endpoints-order.md §12` 第 10 行（`NFF_CLOSE` 行）与 §11 ⑥（审批端点的 `bizType=1` 前置）；</li>
 *   <li>`ADR-0034`（NFF 属异常结案：六条前置 + 主管审批）；</li>
 *   <li>`OrderActionService#nffClose`（`N1`~`N6` + 审批消费）与 `ApprovalService#decide`（`bizType=1` 分支）。</li>
 * </ol>
 *
 * <p><b>权限按契约分两处独立验证</b>：执行动作要 `diagnosis:write`（`TECH`），
 * 审批要 `order:exception_close`（`MGR`）。审批人权限的校验时点在**审批创建时刻**
 * （`ApprovalService` 类注释已登记为已知边界），因此本类既验证"无 `order:exception_close` 者建不了审批"，
 * 也验证"无 `diagnosis:write` 者执行不了动作"，但**不**虚构"动作时刻回溯审批人权限"的断言。
 *
 * <p><b>唯一无法在接口层构造的前置是 `N4`</b>（`qc_required=0`）：`V4` 的 `ck_dr_nff_qc` 已在库层禁止
 * "NFF 且要求质检"的行，故改为在库层隔离验证（见 `shouldEnforceNffWithoutQcAtDatabaseLevel`），
 * 不通过改约束来伪造 `4104`。
 *
 * <p>每条反例都断言四件事：HTTP 状态 + `code` + 主工单状态未变 + `order_status_log` 未增行。
 */
class NffCloseIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_450_000L;
    private static final long BASE_CUSTOMER = 9_450_200L;
    private static final long BASE_DEVICE = 9_450_300L;
    private static final long BASE_ORDER = 9_450_400L;
    private static final long BASE_REVISION = 9_450_500L;
    private static final long BASE_EVIDENCE = 9_450_600L;
    private static final long BASE_APPROVAL = 9_450_700L;
    private static final long BASE_QUOTE = 9_450_800L;
    private static final long BASE_PART = 9_450_900L;

    /** 一条 NFF 单的夹具（全部 id 由 `seq` 派生，测试间互不干扰）。 */
    private record Fixture(long orderId, long revisionId, long evidenceId) {
    }

    private String tokenOf(long seq, String role) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_nff_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + seq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    /** `S30` 单 + 当前诊断（`result=2` NFF、`qc_required=0`）+ 1 张已归属的证据。 */
    private Fixture nffOrder(long seq) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT NFF 客户" + seq, String.format("1392%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-NFF-" + seq, null, 12, "JD");
        createOrder(orderId, customerId, deviceId, BRANCH_MAIN, 30, 0, 1, 0);
        long revisionId = createDiagnosisRevision(BASE_REVISION + seq, orderId, 1, "NFF-FAULT-" + seq, 2,
                false, "it_tech_" + seq);
        long evidenceId = createEvidence(BASE_EVIDENCE + seq, revisionId, "it_tech_" + seq);
        return new Fixture(orderId, revisionId, evidenceId);
    }

    private static String nffBody(long revisionId, Long approvalId, int expectedVersion, String requestId) {
        String approval = approvalId == null ? "null" : String.valueOf(approvalId);
        return """
                {"action":"NFF_CLOSE","expectedVersion":%d,
                 "payload":{"diagnosisRevisionId":%d,"approvalId":%s},
                 "requestId":"%s"}
                """.formatted(expectedVersion, revisionId, approval, requestId);
    }

    private int countOf(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    // ================================================================ 正例

    @Test
    @DisplayName("NFF 全链路：MGR 审批 -> TECH 结案 -> S60 + nff=1 + 流水 event_type=4 + 不产生维修/质检/收费/报告记录")
    void shouldCloseNffWithApprovalAndWriteExceptionLog() throws Exception {
        Fixture f = nffOrder(1);
        String tech = tokenOf(1, "TECH");
        String mgr = tokenOf(91, "MGR");
        int version = versionOf(f.orderId());

        // ① 审批走真实端点（证明审批权限在它自己的闸门上生效，而不是被动作代劳）
        String approvalBody = """
                {"bizType":1,"bizId":%d,"decision":"APPROVED","comment":"NFF 证据充分，同意结案"}
                """.formatted(f.orderId());
        var approvalResult = mvc.perform(postJson("/approvals", mgr, approvalBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.bizType").value(1))
                .andExpect(jsonPath("$.data.bizId").value(f.orderId()))
                .andExpect(jsonPath("$.data.decision").value(1))
                .andReturn();
        Number approvalId = body(approvalResult, "$.data.approvalId");

        // ② 执行动作
        mvc.perform(postJson("/orders/" + f.orderId() + "/actions", tech, newIdemKey(),
                        nffBody(f.revisionId(), approvalId.longValue(), version, "req-nff-000001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(60))
                .andExpect(jsonPath("$.data.statusLabel").value("READY"))
                .andExpect(jsonPath("$.data.version").value(version + 1));

        // ③ 主工单：进 S60、nff 置 1、报价指针清空、检测费保持 0（NFF 免费，ADR-0034）
        assertThat(statusOf(f.orderId())).isEqualTo(60);
        assertThat(versionOf(f.orderId())).isEqualTo(version + 1);
        assertThat(jdbc.queryForObject("SELECT nff FROM repair_order WHERE id = ?", Integer.class, f.orderId()))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT quote_status FROM repair_order WHERE id = ?", Integer.class,
                f.orderId())).isZero();
        assertThat(jdbc.queryForObject("SELECT current_quote_version_id FROM repair_order WHERE id = ?",
                Long.class, f.orderId())).isNull();
        assertThat(jdbc.queryForObject("SELECT inspection_fee FROM repair_order WHERE id = ?",
                java.math.BigDecimal.class, f.orderId())).isEqualByComparingTo("0.00");

        // ④ 流水：恰好 1 行、event_type=4（异常）、动作码与起终点正确、reason 由服务端合成
        assertThat(countLogs(f.orderId())).isEqualTo(1);
        assertThat(countLogsByEventType(f.orderId(), 4)).isEqualTo(1);
        var log = jdbc.queryForMap("""
                SELECT action, from_status, to_status, event_type, reason, operator
                  FROM order_status_log WHERE order_id = ? ORDER BY id DESC LIMIT 1
                """, f.orderId());
        assertThat(log.get("action")).isEqualTo("NFF_CLOSE");
        assertThat(log.get("from_status")).isEqualTo(30);
        assertThat(log.get("to_status")).isEqualTo(60);
        assertThat(log.get("event_type")).isEqualTo(4);
        assertThat(String.valueOf(log.get("reason"))).startsWith("NFF_CLOSE: NFF-FAULT-1");

        // ⑤ 证据归属未被改写（仍挂在诊断版本上，而不是被挪到订单上）
        assertThat(jdbc.queryForObject("SELECT biz_id FROM attachment WHERE id = ?", Long.class, f.evidenceId()))
                .isEqualTo(f.revisionId());
        assertThat(countOf("SELECT COUNT(*) FROM attachment WHERE biz_type = 1 AND biz_id = ?", f.revisionId()))
                .isEqualTo(1);

        // ⑥ 审批记录只被"消费"不被改写
        assertThat(countOf("SELECT COUNT(*) FROM approval_record WHERE biz_type = 1 AND biz_id = ? AND decision = 1",
                f.orderId())).isEqualTo(1);

        // ⑦ 不产生与业务规则矛盾的记录：无质检、无配件占用、无报告、诊断未被改写
        assertThat(countOf("SELECT COUNT(*) FROM qc_check WHERE order_id = ?", f.orderId())).isZero();
        assertThat(countOf("SELECT COUNT(*) FROM part_usage WHERE order_id = ?", f.orderId())).isZero();
        assertThat(countOf("SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ?", f.orderId())).isZero();
        assertThat(countOf("SELECT COUNT(*) FROM report_version WHERE order_id = ?", f.orderId())).isZero();
        assertThat(countOf("SELECT COUNT(*) FROM diagnosis_revision WHERE order_id = ?", f.orderId()))
                .isEqualTo(1);
    }

    // ================================================================ 反例：六条前置

    @Test
    @DisplayName("N1 指定的诊断版本不是当前生效版 -> 200 + 4103，单留在 S30 且流水不增")
    void shouldRejectNffWhenRevisionIsNotCurrent() throws Exception {
        Fixture f = nffOrder(2);
        String tech = tokenOf(2, "TECH");
        // 再造一版诊断并让它成为当前版，然后用旧版 id 结案
        long stale = f.revisionId();
        createDiagnosisRevision(BASE_REVISION + 202, f.orderId(), 2, "NFF-NEW", 2, false, "it_tech_2");
        int version = versionOf(f.orderId());
        long approvalId = createApproval(BASE_APPROVAL + 2, 1, f.orderId(), "it_tech_2", "it_mgr_2", 1, "ok");

        mvc.perform(postJson("/orders/" + f.orderId() + "/actions", tech, newIdemKey(),
                        nffBody(stale, approvalId, version, "req-nff-000002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));

        assertThat(statusOf(f.orderId())).isEqualTo(30);
        assertThat(versionOf(f.orderId())).isEqualTo(version);
        assertThat(countLogs(f.orderId())).isZero();
    }

    @Test
    @DisplayName("N2 诊断结论不是 NFF -> 200 + 4104")
    void shouldRejectNffWhenResultIsNotNff() throws Exception {
        long orderId = orderAt(3);
        long revisionId = createDiagnosisRevision(BASE_REVISION + 3, orderId, 1, "REPAIRABLE", 1, false, "it_t3");
        createEvidence(BASE_EVIDENCE + 3, revisionId, "it_t3");
        int version = versionOf(orderId);
        long approvalId = createApproval(BASE_APPROVAL + 3, 1, orderId, "it_t3", "it_m3", 1, "ok");
        String tech = tokenOf(3, "TECH");

        mvc.perform(postJson("/orders/" + orderId + "/actions", tech, newIdemKey(),
                        nffBody(revisionId, approvalId, version, "req-nff-000003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4104));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("N3 无故障证据附件 -> 200 + 4104（证据只认已改绑到本版 revision 的附件）")
    void shouldRejectNffWithoutEvidence() throws Exception {
        long orderId = orderAt(4);
        long revisionId = createDiagnosisRevision(BASE_REVISION + 4, orderId, 1, "NFF-NO-EVIDENCE", 2, false,
                "it_t4");
        // 附件存在，但挂在订单池（biz_id=0），未改绑到诊断版本
        jdbc.update("""
                INSERT INTO attachment (id, biz_type, biz_id, file_name, content_type, size_bytes, sha256,
                                        storage_key, uploaded_by, created_by, updated_by)
                VALUES (?, 1, 0, 'pool.jpg', 'image/jpeg', 1024, ?, 'it/pool/1', 'it_t4', 'it', 'it')
                """, BASE_EVIDENCE + 4, "0".repeat(64));
        int version = versionOf(orderId);
        long approvalId = createApproval(BASE_APPROVAL + 4, 1, orderId, "it_t4", "it_m4", 1, "ok");
        String tech = tokenOf(4, "TECH");

        mvc.perform(postJson("/orders/" + orderId + "/actions", tech, newIdemKey(),
                        nffBody(revisionId, approvalId, version, "req-nff-000004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4104));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    /**
     * `N4`（NFF 必须 `qc_required=0`）的**隔离验证**。
     *
     * <p><b>为什么不写成 HTTP 级 `4104` 反例</b>：`V4` 的 `ck_dr_nff_qc CHECK (result &lt;&gt; 2 OR qc_required = 0)`
     * 已经在库层禁止了"NFF + 要求质检"这种行，因此 `OrderActionService#nffClose` 里那条
     * `revision.qcRequired != 0 → 4104` 属于**防御性冗余分支**，从任何 API 入口都构造不出来
     * ——硬造只能先 `ALTER TABLE DROP CHECK`，而任务明令不得为让测试通过而改库约束。
     *
     * <p>所以这里改为验证**真正的强制层**：违反 N4 的数据根本落不了库，且失败后不留半条诊断。
     * 这比"接口返回 4104"更强：即使将来有人删掉服务层判断，约束仍然生效。
     */
    @Test
    @DisplayName("N4 NFF+要求质检在库层即不可构造（ck_dr_nff_qc 拒绝），接口层 4104 为防御性冗余")
    void shouldEnforceNffWithoutQcAtDatabaseLevel() {
        long orderId = orderAt(5);

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        createDiagnosisRevision(BASE_REVISION + 5, orderId, 1, "NFF-BUT-QC", 2, true, "it_t5"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class)
                .hasMessageContaining("ck_dr_nff_qc");

        // 失败的 INSERT 不留半条诊断，当前指针也没被改写
        assertThat(countOf("SELECT COUNT(*) FROM diagnosis_revision WHERE order_id = ?", orderId)).isZero();
        assertThat(jdbc.queryForObject("SELECT current_diagnosis_revision_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isNull();
        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("N5a 已消耗配件 -> 200 + 4104（耗过件就不是 NFF）")
    void shouldRejectNffWithConsumedParts() throws Exception {
        long orderId = orderAt(6);
        long revisionId = createDiagnosisRevision(BASE_REVISION + 6, orderId, 1, "NFF-CONSUMED", 2, false, "it_t6");
        createEvidence(BASE_EVIDENCE + 6, revisionId, "it_t6");
        // 先建真实配件行，避免 part_usage 指向不存在的 part（无 FK 不报错，但属悬空引用）
        jdbc.update("""
                INSERT INTO part (id, code, name, unit, ref_price, status, created_by, updated_by)
                VALUES (?, ?, 'IT NFF 配件', '件', 0.00, 1, 'it', 'it')
                """, BASE_PART + 6, "IT-NFF-PART-" + 6);
        jdbc.update("""
                INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty,
                                        unit_price_snapshot, created_by, updated_by)
                VALUES (?, ?, 1, 1.00, 1.00, 0.00, 0.00, 'it', 'it')
                """, orderId, BASE_PART + 6);
        int version = versionOf(orderId);
        long approvalId = createApproval(BASE_APPROVAL + 6, 1, orderId, "it_t6", "it_m6", 1, "ok");
        String tech = tokenOf(6, "TECH");

        mvc.perform(postJson("/orders/" + orderId + "/actions", tech, newIdemKey(),
                        nffBody(revisionId, approvalId, version, "req-nff-000006")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4104));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("N5b 存在未结预留（台账聚合 > 0）-> 200 + 4104（未耗件也不许结案）")
    void shouldRejectNffWithOutstandingReservation() throws Exception {
        long orderId = orderAt(7);
        long revisionId = createDiagnosisRevision(BASE_REVISION + 7, orderId, 1, "NFF-RESERVED", 2, false, "it_t7");
        createEvidence(BASE_EVIDENCE + 7, revisionId, "it_t7");
        // 只有 RESERVE(2)、没有 CONSUME(4)：part_usage 为 0，但台账聚合未结
        jdbc.update("""
                INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty,
                                            before_on_hand, after_on_hand, before_reserved, after_reserved,
                                            biz_key, operator, operated_at, created_by, created_at,
                                            updated_by, updated_at)
                VALUES (?, 1, ?, 2, 1.00, 10.00, 10.00, 0.00, 1.00, ?, 'it', NOW(3), 'it', NOW(3), 'it', NOW(3))
                """, BASE_PART + 7, orderId, orderId + ":" + (BASE_PART + 7) + ":2:it-nff-7");
        int version = versionOf(orderId);
        long approvalId = createApproval(BASE_APPROVAL + 7, 1, orderId, "it_t7", "it_m7", 1, "ok");
        String tech = tokenOf(7, "TECH");

        mvc.perform(postJson("/orders/" + orderId + "/actions", tech, newIdemKey(),
                        nffBody(revisionId, approvalId, version, "req-nff-000007")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4104));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("N6 报价已确认（不可再 NFF）-> 200 + 4105")
    void shouldRejectNffWhenQuoteAlreadyConfirmed() throws Exception {
        long orderId = orderAt(8);
        long revisionId = createDiagnosisRevision(BASE_REVISION + 8, orderId, 1, "NFF-WITH-QUOTE", 2, false,
                "it_t8");
        createEvidence(BASE_EVIDENCE + 8, revisionId, "it_t8");
        long quoteId = BASE_QUOTE + 8;
        jdbc.update("""
                INSERT INTO quote_version (id, order_id, version_no, status, snapshot_json, snapshot_hash,
                                           confirmed_by, confirmed_at, created_by, updated_by)
                VALUES (?, ?, 1, 3, '{}', ?, 'it_cs8', NOW(3), 'it_cs8', 'it_cs8')
                """, quoteId, orderId, "a".repeat(64));
        jdbc.update("""
                UPDATE repair_order SET quote_status = 3, current_quote_version_id = ?, version = version + 1,
                                       updated_by = 'it', updated_at = NOW(3) WHERE id = ?
                """, quoteId, orderId);
        int version = versionOf(orderId);
        long approvalId = createApproval(BASE_APPROVAL + 8, 1, orderId, "it_t8", "it_m8", 1, "ok");
        String tech = tokenOf(8, "TECH");

        mvc.perform(postJson("/orders/" + orderId + "/actions", tech, newIdemKey(),
                        nffBody(revisionId, approvalId, version, "req-nff-000008")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4105));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    // ================================================================ 反例：审批

    @Test
    @DisplayName("无审批记录 -> 200 + 4107（NFF 不能无审批结案）")
    void shouldRejectNffWithoutApproval() throws Exception {
        Fixture f = nffOrder(9);
        String tech = tokenOf(9, "TECH");
        int version = versionOf(f.orderId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/actions", tech, newIdemKey(),
                        nffBody(f.revisionId(), BASE_APPROVAL + 999, version, "req-nff-000009")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4107));

        assertThat(statusOf(f.orderId())).isEqualTo(30);
        assertThat(countLogs(f.orderId())).isZero();
    }

    @Test
    @DisplayName("审批被驳回（decision=2）-> 200 + 4107")
    void shouldRejectNffWithRejectedApproval() throws Exception {
        Fixture f = nffOrder(10);
        String tech = tokenOf(10, "TECH");
        int version = versionOf(f.orderId());
        long approvalId = createApproval(BASE_APPROVAL + 10, 1, f.orderId(), "it_tech_10", "it_mgr_10", 2,
                "证据不足");

        mvc.perform(postJson("/orders/" + f.orderId() + "/actions", tech, newIdemKey(),
                        nffBody(f.revisionId(), approvalId, version, "req-nff-000010")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4107));

        assertThat(statusOf(f.orderId())).isEqualTo(30);
        assertThat(countLogs(f.orderId())).isZero();
    }

    @Test
    @DisplayName("审批 bizType 不是 1（拿折扣审批冒充 NFF）-> 200 + 4107")
    void shouldRejectNffWithApprovalOfWrongBizType() throws Exception {
        Fixture f = nffOrder(11);
        String tech = tokenOf(11, "TECH");
        int version = versionOf(f.orderId());
        long approvalId = createApproval(BASE_APPROVAL + 11, 2, f.orderId(), "it_tech_11", "it_mgr_11", 1, "ok");

        mvc.perform(postJson("/orders/" + f.orderId() + "/actions", tech, newIdemKey(),
                        nffBody(f.revisionId(), approvalId, version, "req-nff-000011")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4107));

        assertThat(statusOf(f.orderId())).isEqualTo(30);
        assertThat(countLogs(f.orderId())).isZero();
    }

    // ================================================================ 反例：权限 / 状态 / 参数

    @Test
    @DisplayName("审批权限独立：CS 无 order:exception_close -> 建审批真实 403；MGR 有 -> 200")
    void shouldRequireExceptionClosePermissionOnApprovalEndpoint() throws Exception {
        Fixture f = nffOrder(12);
        String cs = tokenOf(12, "CS");
        String mgr = tokenOf(92, "MGR");
        String body = """
                {"bizType":1,"bizId":%d,"decision":"APPROVED","comment":"x"}
                """.formatted(f.orderId());

        mvc.perform(postJson("/approvals", cs, body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        assertThat(countOf("SELECT COUNT(*) FROM approval_record WHERE biz_id = ? AND biz_type = 1",
                f.orderId())).isZero();

        mvc.perform(postJson("/approvals", mgr, body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(countOf("SELECT COUNT(*) FROM approval_record WHERE biz_id = ? AND biz_type = 1",
                f.orderId())).isEqualTo(1);
    }

    @Test
    @DisplayName("执行权限：CS 无 diagnosis:write -> 真实 403，且不写流水")
    void shouldRejectNffWithoutDiagnosisWritePermission() throws Exception {
        Fixture f = nffOrder(13);
        String cs = tokenOf(13, "CS");
        int version = versionOf(f.orderId());
        long approvalId = createApproval(BASE_APPROVAL + 13, 1, f.orderId(), "it_tech_13", "it_mgr_13", 1, "ok");

        mvc.perform(postJson("/orders/" + f.orderId() + "/actions", cs, newIdemKey(),
                        nffBody(f.revisionId(), approvalId, version, "req-nff-000013")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        assertThat(statusOf(f.orderId())).isEqualTo(30);
        assertThat(countLogs(f.orderId())).isZero();
    }

    @Test
    @DisplayName("状态前置：S40 上 NFF_CLOSE -> 400 + 4101（非法迁移，ADR-0052）")
    void shouldRejectNffFromRepairingState() throws Exception {
        long orderId = orderAt(14, 40);
        String tech = tokenOf(14, "TECH");

        mvc.perform(postJson("/orders/" + orderId + "/actions", tech, newIdemKey(),
                        nffBody(BASE_REVISION + 14, BASE_APPROVAL + 14, versionOf(orderId), "req-nff-000014")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4101));

        assertThat(statusOf(orderId)).isEqualTo(40);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("参数：缺 approvalId -> 400 + 400（参数类，不是 4107）")
    void shouldRejectNffWithoutApprovalIdInPayload() throws Exception {
        Fixture f = nffOrder(15);
        String tech = tokenOf(15, "TECH");
        int version = versionOf(f.orderId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/actions", tech, newIdemKey(),
                        nffBody(f.revisionId(), null, version, "req-nff-000015")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        assertThat(statusOf(f.orderId())).isEqualTo(30);
        assertThat(countLogs(f.orderId())).isZero();
    }

    // ================================================================ 夹具

    /** 只建单（不建诊断），供"诊断结论不是 NFF"与"状态非法"两条反例使用。 */
    private long orderAt(long seq) {
        return orderAt(seq, 30);
    }

    private long orderAt(long seq, int status) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT NFF 客户" + seq, String.format("1392%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-NFF-" + seq, null, 12, "JD");
        return createOrder(orderId, customerId, deviceId, BRANCH_MAIN, status, 0, 1, 0);
    }
}
