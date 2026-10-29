package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 客户拒绝报价（`POST /orders/{id}/quotes/{vid}/reject`，`endpoints-quote-part.md §4`）的接口级验收。
 *
 * <p>**真实路径以此为准**：`QuoteController` 的类级映射是 `/orders/{id}/quotes`，方法级是 `/{vid}/reject`
 * ——不是审计任务书里写的 `/api/quotes/{vid}/reject`（`/api` 是 context-path，MockMvc 不带）。
 *
 * <p><b>这条路径此前零测试</b>（审计 A-02），而它是"客户不同意报价"的唯一入口，直接决定
 * ① 历史报价是否被销毁、② 主工单是否被错误推进、③ 客户能否越权拒别人的单。
 *
 * <p>契约要点（`§4`）：`SENT → REJECTED`，**订单留在 `S30`**（不取消、不回退）；`void_reason` 全列不动
 * （拒绝是 `status=4`，不是 `status=5 作废`）；写一行 `event_type=6` 的字段变更流水（`quoteStatus 2→4`）。
 */
class QuoteRejectIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_460_000L;
    private static final long BASE_CUSTOMER = 9_460_200L;
    private static final long BASE_DEVICE = 9_460_300L;
    private static final long BASE_ORDER = 9_460_400L;
    private static final long BASE_QUOTE = 9_460_500L;
    private static final long BASE_ITEM = 9_460_600L;

    /** 事务管理器：仅用于在测试事务内开 `NESTED`（savepoint）边界验证回滚语义。 */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.transaction.PlatformTransactionManager txManager;

    private String tokenOf(long seq, String role) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_qr_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + seq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    /** `S30` + 一张 `SENT` 报价（含 2 条明细）的夹具。 */
    private record Fixture(long orderId, long customerId, long quoteId) {
    }

    private Fixture sentQuote(long seq) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        long quoteId = BASE_QUOTE + seq;
        createCustomer(customerId, "IT 拒绝客户" + seq, String.format("1393%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-QR-" + seq, null, 12, "JD");
        // quote_status=2（已发送）与报价版本状态保持一致
        createOrder(orderId, customerId, deviceId, BRANCH_MAIN, 30, 0, 1, 2);
        jdbc.update("""
                INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                                           tax_rate, snapshot_json, snapshot_hash, sent_at, created_by, updated_by)
                VALUES (?, ?, 1, 2, 200.00, 26.00, 226.00, 0.1300, '{}', ?, NOW(3), 'it_cs', 'it_cs')
                """, quoteId, orderId, "b".repeat(64));
        for (int line = 1; line <= 2; line++) {
            jdbc.update("""
                    INSERT INTO quote_item (id, quote_version_id, line_no, item_type, part_id, name_snapshot,
                                            unit_snapshot, unit_price, qty, amount, created_by, updated_by)
                    VALUES (?, ?, ?, 1, NULL, ?, '项', ?, 1.00, ?, 'it_cs', 'it_cs')
                    """, BASE_ITEM + seq * 10 + line, quoteId, line, "IT 维修项" + line,
                    line == 1 ? "100.00" : "100.00", line == 1 ? "100.00" : "100.00");
        }
        jdbc.update("""
                UPDATE repair_order SET current_quote_version_id = ?, version = version + 1,
                                       updated_by = 'it', updated_at = NOW(3) WHERE id = ?
                """, quoteId, orderId);
        return new Fixture(orderId, customerId, quoteId);
    }

    private static String rejectBody(String reason, int expectedVersion, String requestId) {
        return """
                {"reason":"%s","expectedVersion":%d,"requestId":"%s"}
                """.formatted(reason, expectedVersion, requestId);
    }

    private int countOf(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private int quoteStatusOf(long quoteId) {
        Integer value = jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?", Integer.class, quoteId);
        return value == null ? -1 : value;
    }

    // ================================================================ 正例

    @Test
    @DisplayName("客户本人拒绝 SENT 报价 -> SENT(2)→REJECTED(4)、主单留在 S30、写 event_type=6 流水")
    void shouldRejectQuoteByCustomerAndKeepOrderAtPendingApproval() throws Exception {
        Fixture f = sentQuote(1);
        String token = customerToken(f.customerId());
        int version = versionOf(f.orderId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject", token,
                        newIdemKey(), rejectBody("价格太高", version, "req-qr-000001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.versionId").value(f.quoteId()))
                .andExpect(jsonPath("$.data.quoteStatusCode").value(4));

        // 报价版本：只改 status，不删行
        assertThat(quoteStatusOf(f.quoteId())).isEqualTo(4);
        assertThat(countOf("SELECT COUNT(*) FROM quote_version WHERE id = ?", f.quoteId())).isEqualTo(1);
        // 主工单：留在 S30，指针仍指向该版本，quote_status=4
        assertThat(statusOf(f.orderId())).isEqualTo(30);
        assertThat(versionOf(f.orderId())).isEqualTo(version + 1);
        assertThat(jdbc.queryForObject("SELECT quote_status FROM repair_order WHERE id = ?", Integer.class,
                f.orderId())).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT current_quote_version_id FROM repair_order WHERE id = ?",
                Long.class, f.orderId())).isEqualTo(f.quoteId());
        // 流水：字段变更（event_type=6），起终点同为 S30
        assertThat(countLogs(f.orderId())).isEqualTo(1);
        var log = jdbc.queryForMap("""
                SELECT action, event_type, from_status, to_status FROM order_status_log
                 WHERE order_id = ? ORDER BY id DESC LIMIT 1
                """, f.orderId());
        assertThat(log.get("action")).isEqualTo("QUOTE_REJECT");
        assertThat(log.get("event_type")).isEqualTo(6);
        assertThat(log.get("from_status")).isEqualTo(30);
        assertThat(log.get("to_status")).isEqualTo(30);
        // 明细未被删：历史仍可查（拒绝不等于抹除报价）
        assertThat(countOf("SELECT COUNT(*) FROM quote_item WHERE quote_version_id = ?", f.quoteId()))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("拒绝后历史仍可查：GET /orders/{id}/quotes 返回该版本 REJECTED + 2 条明细 + isCurrent=true")
    void shouldKeepQuoteHistoryQueryableAfterReject() throws Exception {
        Fixture f = sentQuote(2);
        String token = customerToken(f.customerId());
        int version = versionOf(f.orderId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject", token,
                        newIdemKey(), rejectBody("不修了", version, "req-qr-000002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // 员工视角查列表（客户令牌只有 *:self，列表端点要 order:read）
        String cs = tokenOf(2, "CS");
        mvc.perform(getJson("/orders/" + f.orderId() + "/quotes", cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].versionId").value(f.quoteId()))
                .andExpect(jsonPath("$.data.records[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.data.records[0].isCurrent").value(true))
                .andExpect(jsonPath("$.data.records[0].items.length()").value(2));
    }

    @Test
    @DisplayName("员工持 quote:confirm 可代客拒绝 -> 200（与 order:exception_close 无关）")
    void shouldAllowStaffWithQuoteConfirmToReject() throws Exception {
        Fixture f = sentQuote(3);
        String cs = tokenOf(3, "CS");
        int version = versionOf(f.orderId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject", cs,
                        newIdemKey(), rejectBody("客户电话表示不修", version, "req-qr-000003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(quoteStatusOf(f.quoteId())).isEqualTo(4);
        assertThat(statusOf(f.orderId())).isEqualTo(30);
    }

    // ================================================================ 反例：权限

    @Test
    @DisplayName("TECH 无 quote:confirm 且非本单客户 -> 真实 403，报价与流水均不变")
    void shouldRejectTechnicianWithoutQuoteConfirm() throws Exception {
        Fixture f = sentQuote(4);
        String tech = tokenOf(4, "TECH");
        int version = versionOf(f.orderId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject", tech,
                        newIdemKey(), rejectBody("越权拒绝", version, "req-qr-000004")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        assertThat(quoteStatusOf(f.quoteId())).isEqualTo(2);
        assertThat(countLogs(f.orderId())).isZero();
    }

    @Test
    @DisplayName("客户 A 拒绝客户 B 的单 -> 真实 403（客户只能拒自己的报价）")
    void shouldRejectCustomerOfAnotherOrder() throws Exception {
        Fixture f = sentQuote(5);
        String otherCustomer = customerToken(BASE_CUSTOMER + 999);
        int version = versionOf(f.orderId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject", otherCustomer,
                        newIdemKey(), rejectBody("不是我的单", version, "req-qr-000005")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        assertThat(quoteStatusOf(f.quoteId())).isEqualTo(2);
        assertThat(countLogs(f.orderId())).isZero();
    }

    // ================================================================ 反例：状态 / 版本

    @Test
    @DisplayName("非 S30（S40 已开工）拒绝 -> 200 + 4101，报价仍 SENT")
    void shouldRejectQuoteFromWrongOrderState() throws Exception {
        long customerId = BASE_CUSTOMER + 6;
        long orderId = BASE_ORDER + 6;
        long quoteId = BASE_QUOTE + 6;
        createCustomer(customerId, "IT 拒绝客户6", String.format("1393%07d", 6));
        createDevice(BASE_DEVICE + 6, customerId, "SN-IT-QR-6", null, 12, "JD");
        createOrder(orderId, customerId, BASE_DEVICE + 6, BRANCH_MAIN, 40, 0, 1, 3);
        jdbc.update("""
                INSERT INTO quote_version (id, order_id, version_no, status, snapshot_json, snapshot_hash,
                                           confirmed_by, confirmed_at, created_by, updated_by)
                VALUES (?, ?, 1, 3, '{}', ?, 'it_cs', NOW(3), 'it_cs', 'it_cs')
                """, quoteId, orderId, "c".repeat(64));
        String token = customerToken(customerId);

        mvc.perform(postJson("/orders/" + orderId + "/quotes/" + quoteId + "/reject", token, newIdemKey(),
                        rejectBody("想拒", versionOf(orderId), "req-qr-000006")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4101));

        assertThat(statusOf(orderId)).isEqualTo(40);
        assertThat(quoteStatusOf(quoteId)).isEqualTo(3);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("拒绝 DRAFT（未发送）报价 -> 200 + 4105，状态不变")
    void shouldRejectDraftQuote() throws Exception {
        long customerId = BASE_CUSTOMER + 7;
        long orderId = BASE_ORDER + 7;
        long quoteId = BASE_QUOTE + 7;
        createCustomer(customerId, "IT 拒绝客户7", String.format("1393%07d", 7));
        createDevice(BASE_DEVICE + 7, customerId, "SN-IT-QR-7", null, 12, "JD");
        createOrder(orderId, customerId, BASE_DEVICE + 7, BRANCH_MAIN, 30, 0, 1, 1);
        jdbc.update("""
                INSERT INTO quote_version (id, order_id, version_no, status, snapshot_json, snapshot_hash,
                                           created_by, updated_by)
                VALUES (?, ?, 1, 1, '{}', ?, 'it_cs', 'it_cs')
                """, quoteId, orderId, "d".repeat(64));
        String token = customerToken(customerId);

        mvc.perform(postJson("/orders/" + orderId + "/quotes/" + quoteId + "/reject", token, newIdemKey(),
                        rejectBody("草稿不能拒", versionOf(orderId), "req-qr-000007")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4105));

        assertThat(quoteStatusOf(quoteId)).isEqualTo(1);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("报价版本不属于本单 -> 404（不泄露他单存在性）")
    void shouldRejectQuoteOfAnotherOrder() throws Exception {
        Fixture f = sentQuote(8);
        Fixture other = sentQuote(9);
        String token = customerToken(f.customerId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + other.quoteId() + "/reject", token,
                        newIdemKey(), rejectBody("串单", versionOf(f.orderId()), "req-qr-000008")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        assertThat(quoteStatusOf(other.quoteId())).isEqualTo(2);
        assertThat(countLogs(f.orderId())).isZero();
    }

    // ================================================================ 幂等与无部分修改

    @Test
    @DisplayName("同键同体重放 -> 回放首次响应，不写第二条流水、不改两次状态")
    void shouldReplayRejectIdempotently() throws Exception {
        Fixture f = sentQuote(10);
        String token = customerToken(f.customerId());
        int version = versionOf(f.orderId());
        String idemKey = newIdemKey();
        String body = rejectBody("重复提交", version, "req-qr-000010");

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject", token,
                        idemKey, body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.quoteStatusCode").value(4));

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject", token,
                        idemKey, body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.quoteStatusCode").value(4));

        assertThat(countLogs(f.orderId())).isEqualTo(1);
        assertThat(quoteStatusOf(f.quoteId())).isEqualTo(4);
    }

    @Test
    @DisplayName("同键异体 -> 422 + 4202 + data.reason=IDEMPOTENCY_KEY_REUSED，业务不执行")
    void shouldRejectIdempotencyKeyReuse() throws Exception {
        Fixture f = sentQuote(11);
        String token = customerToken(f.customerId());
        int version = versionOf(f.orderId());
        String idemKey = newIdemKey();

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject", token,
                        idemKey, rejectBody("第一次原因", version, "req-qr-000011")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject", token,
                        idemKey, rejectBody("换了个原因", version, "req-qr-000012")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(4202))
                .andExpect(jsonPath("$.data.reason").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(countLogs(f.orderId())).isEqualTo(1);
    }

    /**
     * "失败不留部分修改"必须观测**真实的回滚边界**。
     *
     * <p>为什么不能直接断言：本类跑在测试托管事务里，服务的 `@Transactional` 会**加入**它（`REQUIRED`），
     * 异常只是把事务标记 rollback-only，`rejectOneShot` 写下的 `status=4` 在方法返回前**仍然可见**，
     * 直接断言会得到一个假的 4。
     *
     * <p>做法：在测试事务内开一个 **`NESTED`（savepoint）** 边界再发请求。服务失败后该边界被标记 rollback-only，
     * `TransactionTemplate` 提交时回滚到 savepoint 而非提交——于是 `status=4` 被真正撤销，
     * 断言 `status=2` 才有意义。整个过程仍在外层测试事务内，夹具照常自动回滚，无需手工清理
     * （报价非草稿后触发器禁止 DELETE，本来也删不掉）。
     */
    @Test
    @DisplayName("expectedVersion 过期 -> 409 + 4106，且报价回滚为 SENT（savepoint 边界，无部分修改）")
    void shouldRollbackQuoteWhenExpectedVersionStale() throws Exception {
        Fixture f = sentQuote(12);
        String token = customerToken(f.customerId());
        int stale = versionOf(f.orderId()) - 1;

        org.springframework.transaction.support.TransactionTemplate nested =
                new org.springframework.transaction.support.TransactionTemplate(txManager);
        nested.setPropagationBehavior(
                org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
        try {
            nested.executeWithoutResult(s -> {
                try {
                    mvc.perform(postJson("/orders/" + f.orderId() + "/quotes/" + f.quoteId() + "/reject",
                                    token, newIdemKey(), rejectBody("版本冲突", stale, "req-qr-000012")))
                            .andExpect(status().isConflict())
                            .andExpect(jsonPath("$.code").value(4106))
                            .andExpect(jsonPath("$.data.currentVersion").value(stale + 1));
                    // 边界内断言：报价确实被写成了 4（证明后置断言看到的是"回滚"，而不是"从未写入"）
                    assertThat(quoteStatusOf(f.quoteId())).isEqualTo(4);
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            });
        } catch (org.springframework.transaction.UnexpectedRollbackException expected) {
            // 服务事务被标记 rollback-only，savepoint 已回滚——这正是要验证的边界行为
        }

        // 关键：rejectOneShot 先于订单 UPDATE；回滚后报价必须仍是 SENT，且无流水
        assertThat(quoteStatusOf(f.quoteId())).isEqualTo(2);
        assertThat(statusOf(f.orderId())).isEqualTo(30);
        assertThat(countLogs(f.orderId())).isZero();
    }
}
