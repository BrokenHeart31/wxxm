package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 交付 + 质保期落定的接口级验收（`T-P206`；契约 `docs/api/endpoints-order.md §10` 第 6 行 `DELIVER`、
 * `api-spec §9 B6 ⑥`）。
 *
 * <p>**本类要证明的核心一句话**：`DELIVER` 用**一条**条件 UPDATE 同写 8 个字段
 * （`status=70`/`delivered_at`/`receiver_name`/`receiver_phone`/`signature_attachment_id`/`paid_amount`/
 * `warranty_months`/`warranty_end_at`），质保到期日 = 交付日 + **3 个月**（服务端常量），
 * 并**同事务**生成 1 个报告草稿；之后本单进入终态，任何 `/actions` 都是 `400` + `4102`。
 *
 * <p>证明方式（不断言 SQL 文本）：事后查"8 列全部非空 + 流水恰好 1 行"，以及
 * `warranty_end_at == delivered_at + 3 月`。
 */
class DeliverIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_461_000L;
    private static final long BASE_CUSTOMER = 9_461_200L;
    private static final long BASE_DEVICE = 9_461_300L;
    private static final long BASE_ORDER = 9_461_400L;
    private static final long BASE_SIGN = 9_461_500L;
    private static final long BASE_QUOTE = 9_461_600L;
    private static final long BASE_QC = 9_461_700L;
    private static final long BASE_REVISION = 9_461_800L;

    private String tokenOf(long seq, String role) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_dl_" + role.toLowerCase(Locale.ROOT) + "_" + seq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    /** `S60` + 在保 + 已确认报价 + 通过质检 + 已绑定的交付签名附件。 */
    private long deliverableOrderAt(long seq) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 交付客户" + seq, String.format("1396%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-DL-" + seq, LocalDate.now().minusMonths(3), 12, "JD");
        createOrder(orderId, customerId, deviceId, BRANCH_MAIN, 60, 0, 1, 3);
        createDiagnosisRevision(BASE_REVISION + seq, orderId, 1, "POWER", 1, true, "it_dl_mgr_1");

        long quoteId = BASE_QUOTE + seq;
        jdbc.update("""
                INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                                           tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                                           confirmed_by, confirmed_at, created_by, updated_by)
                VALUES (?, ?, 1, 3, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00, '{}', ?, 'it', NOW(3), 'it', 'it')
                """, quoteId, orderId, sha256Of(quoteId));
        jdbc.update("UPDATE repair_order SET current_quote_version_id = ?, version = version + 1 WHERE id = ?",
                quoteId, orderId);

        long qcId = BASE_QC + seq;
        jdbc.update("""
                INSERT INTO qc_check (id, order_id, round_no, result, inspector, checked_at, created_by, updated_by)
                VALUES (?, ?, 1, 1, 'it_qc', NOW(3), 'it', 'it')
                """, qcId, orderId);

        long signId = BASE_SIGN + seq;
        jdbc.update("""
                INSERT INTO attachment (id, biz_type, biz_id, file_name, content_type, size_bytes, sha256,
                                        storage_key, uploaded_by, created_by, updated_by)
                VALUES (?, 3, ?, 'it-sign.jpg', 'image/jpeg', 2048, ?, ?, 'it_dl_mgr_1', 'it', 'it')
                """, signId, orderId, sha256Of(signId), "it/sign/" + signId);
        return orderId;
    }

    @Test
    @DisplayName("DELIVER：一条 UPDATE 写完 8 列、质保 +3 月、同事务生成报告草稿、之后终态 400/4102")
    void shouldDeliverWithWarrantyAndReportDraftInOneShot() throws Exception {
        String mgr = tokenOf(1, "MGR");
        long orderId = deliverableOrderAt(1);
        long signId = BASE_SIGN + 1;
        int version = versionOf(orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(), """
                        {"action":"DELIVER","expectedVersion":%d,"payload":{
                           "receiverName":"IT 签收人","receiverPhone":"13900001111",
                           "signatureAttachmentId":%d,"paidAmount":"113.00"},
                         "requestId":"req-dl-000001"}
                        """.formatted(version, signId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(70))
                .andExpect(jsonPath("$.data.effects.reportDraftId").isNumber());

        assertThat(statusOf(orderId)).isEqualTo(70);
        assertThat(versionOf(orderId)).isEqualTo(version + 1);

        // 8 列一次写完：status + 7 个交付列全部非空
        Integer complete = jdbc.queryForObject("""
                SELECT COUNT(*) FROM repair_order
                 WHERE id = ?
                   AND status = 70
                   AND delivered_at IS NOT NULL
                   AND receiver_name IS NOT NULL
                   AND receiver_phone IS NOT NULL
                   AND signature_attachment_id IS NOT NULL
                   AND paid_amount IS NOT NULL
                   AND warranty_months IS NOT NULL
                   AND warranty_end_at IS NOT NULL
                """, Integer.class, orderId);
        assertThat(complete).isEqualTo(1);

        // 质保期：交付日 + 3 个月（服务端常量），月末边界由 plusMonths 处理
        LocalDateTime deliveredAt = jdbc.queryForObject(
                "SELECT delivered_at FROM repair_order WHERE id = ?", LocalDateTime.class, orderId);
        LocalDate warrantyEndAt = jdbc.queryForObject(
                "SELECT warranty_end_at FROM repair_order WHERE id = ?", LocalDate.class, orderId);
        assertThat(warrantyEndAt).isEqualTo(deliveredAt.toLocalDate().plusMonths(3));
        assertThat(jdbc.queryForObject("SELECT warranty_months FROM repair_order WHERE id = ?", Integer.class,
                orderId)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT paid_amount FROM repair_order WHERE id = ?",
                java.math.BigDecimal.class, orderId)).isEqualByComparingTo("113.00");

        // 流水恰好 1 行：event_type=1、action=DELIVER、50 -> 70
        assertThat(countLogs(orderId)).isEqualTo(1);
        assertThat(countLogsByEventType(orderId, 1)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM order_status_log
                 WHERE order_id = ? AND action = 'DELIVER' AND from_status = 60 AND to_status = 70
                """, Integer.class, orderId)).isEqualTo(1);

        // 同事务生成报告草稿：1 行 status=1，且订单指针指向它
        Long draftId = jdbc.queryForObject(
                "SELECT id FROM report_version WHERE order_id = ? AND status = 1", Long.class, orderId);
        assertThat(draftId).isNotNull();
        assertThat(jdbc.queryForObject("SELECT current_report_version_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isEqualTo(draftId);
        // 草稿快照里必须含交付块（由动作上下文传入，而不是读库读到的空值）
        String snapshot = jdbc.queryForObject("SELECT snapshot_json FROM report_version WHERE id = ?",
                String.class, draftId);
        assertThat(snapshot).contains("deliveredAt").contains("warrantyEndAt").contains("IT 签收人");

        // 终态：任何 /actions -> 400 + 4102
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(), """
                        {"action":"ROLLBACK_STEP","expectedVersion":%d,
                         "payload":{"reason":"想回退"},"requestId":"req-dl-000002"}
                        """.formatted(versionOf(orderId))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4102))
                .andExpect(jsonPath("$.data.terminal").value(true))
                .andExpect(jsonPath("$.data.allowedActions").isEmpty());
        assertThat(statusOf(orderId)).isEqualTo(70);
        assertThat(countLogs(orderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("实收小于应收 -> 200 + 4103 + data.receivableAmount（超保单）")
    void shouldRejectDeliverWhenPaidLessThanReceivable() throws Exception {
        String mgr = tokenOf(2, "MGR");
        long orderId = deliverableOrderAt(2);
        // 改成超保（warranty_status=2）：应收 = 报价 113.00 + 检测费 0 = 113.00
        jdbc.update("UPDATE repair_order SET warranty_status = 2 WHERE id = ?", orderId);
        long signId = BASE_SIGN + 2;

        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(), """
                        {"action":"DELIVER","expectedVersion":%d,"payload":{
                           "receiverName":"IT 签收人","receiverPhone":"13900002222",
                           "signatureAttachmentId":%d,"paidAmount":"10.00"},
                         "requestId":"req-dl-000011"}
                        """.formatted(versionOf(orderId), signId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103))
                .andExpect(jsonPath("$.data.receivableAmount").value("113.00"));
        assertThat(statusOf(orderId)).isEqualTo(60);
        assertThat(countLogs(orderId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_version WHERE order_id = ?", Integer.class,
                orderId)).isZero();
    }

    @Test
    @DisplayName("已有未签发草稿 -> DELIVER 复用它，不新建第二份")
    void shouldReuseExistingDraftOnDeliver() throws Exception {
        String mgr = tokenOf(3, "MGR");
        String cs = tokenOf(4, "CS");
        long orderId = deliverableOrderAt(3);

        // 先显式生成一版草稿
        mvc.perform(postJson("/orders/" + orderId + "/reports", cs, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-dl-000021"}
                        """.formatted(versionOf(orderId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        Long draftId = jdbc.queryForObject(
                "SELECT id FROM report_version WHERE order_id = ? AND status = 1", Long.class, orderId);
        assertThat(draftId).isNotNull();

        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(), """
                        {"action":"DELIVER","expectedVersion":%d,"payload":{
                           "receiverName":"IT 签收人","receiverPhone":"13900003333",
                           "signatureAttachmentId":%d,"paidAmount":"113.00"},
                         "requestId":"req-dl-000022"}
                        """.formatted(versionOf(orderId), BASE_SIGN + 3)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.effects.reportDraftId").value(draftId));
        // 仍然只有 1 份草稿
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_version WHERE order_id = ?", Integer.class,
                orderId)).isEqualTo(1);
    }
}
