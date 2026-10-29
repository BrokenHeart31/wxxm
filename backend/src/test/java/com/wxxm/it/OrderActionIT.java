package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 非法状态迁移的接口级验收（`T-P214`/`T-P202`；矩阵 `docs/design/12-p2-contract-deltas.md §6`
 * 的 `M-ACT-22`~`M-ACT-28`，逐条对应一个测试方法）。
 *
 * <p>**每条都断言五件事**（`§6` 开头的口径）：`HTTP 400` + `code` + `data.allowedActions` +
 * 主工单状态未变 + `order_status_log` 未增行。
 *
 * <p>两条 `ADR-0052` 的推论也在这里钉死：
 * ① 终态先于权限（无权限者打终态单 → `400/4102` 而不是 `403`）；
 * ② 边非法先于版本冲突（用**过期** `expectedVersion` 打非法边 → `400/4101` 而不是 `409/4106`）。
 */
class OrderActionIT extends AbstractOrderItSupport {

    private static final long BASE_CUSTOMER = 9_410_200L;
    private static final long BASE_DEVICE = 9_410_300L;
    private static final long BASE_ORDER = 9_410_400L;

    private String tokenOf(long userSeq, String role) throws Exception {
        long userId = 9_410_000L + userSeq;
        String username = "it_oa_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + userSeq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    /** 造一个指定状态的单（每个测试用自己的 seq，互不干扰）。 */
    private long orderAt(long seq, int status) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        String phone = String.format("1391%07d", seq);
        createCustomer(customerId, "IT 动作客户" + seq, phone);
        createDevice(deviceId, customerId, "SN-IT-OA-" + seq, null, 12, "JD");
        return createOrder(orderId, customerId, deviceId, BRANCH_MAIN, status, 0, 0, 0);
    }

    private static String body(String action, int expectedVersion, String payload) {
        return """
                {"action":"%s","expectedVersion":%d,"payload":%s,"requestId":"req-oa-%06d"}
                """.formatted(action, expectedVersion, payload, System.nanoTime() % 1000000);
    }

    @Test
    @DisplayName("M-ACT-22 跳阶段：S10 上 PASS_QC -> 400/4101 + allowedActions=[START_DIAGNOSIS,CANCEL_EARLY]")
    void shouldRejectSkipStageAtS10() throws Exception {
        String token = tokenOf(1, "ADMIN");
        long orderId = orderAt(1, 10);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("PASS_QC", 0, "{\"qcCheckId\":1}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4101))
                .andExpect(jsonPath("$.data.currentStatus").value(10))
                .andExpect(jsonPath("$.data.currentStatusLabel").value("RECEIVED"))
                .andExpect(jsonPath("$.data.action").value("PASS_QC"))
                .andExpect(jsonPath("$.data.terminal").value(false))
                .andExpect(jsonPath("$.data.allowedActions", contains("START_DIAGNOSIS", "CANCEL_EARLY")));

        assertThat(statusOf(orderId)).isEqualTo(10);
        assertThat(versionOf(orderId)).isZero();
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("M-ACT-23 越级：S10 上 DELIVER -> 400/4101，且交付字段全 NULL")
    void shouldRejectDeliverFromReceived() throws Exception {
        String token = tokenOf(2, "ADMIN");
        long orderId = orderAt(2, 10);

        String payload = """
                {"receiverName":"IT 签收","receiverPhone":"13900000001",
                 "signatureAttachmentId":1,"paidAmount":"0.00"}
                """;
        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("DELIVER", 0, payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4101))
                .andExpect(jsonPath("$.data.allowedActions", contains("START_DIAGNOSIS", "CANCEL_EARLY")));

        assertThat(statusOf(orderId)).isEqualTo(10);
        Integer notNull = jdbc.queryForObject("""
                SELECT COUNT(*) FROM repair_order
                 WHERE id = ? AND (receiver_name IS NOT NULL OR paid_amount IS NOT NULL
                                   OR delivered_at IS NOT NULL OR warranty_end_at IS NOT NULL)
                """, Integer.class, orderId);
        assertThat(notNull).isZero();
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("M-ACT-24 重复动作：S20 上 START_DIAGNOSIS -> 400/4101 + allowedActions 三项")
    void shouldRejectDuplicateStart() throws Exception {
        String token = tokenOf(3, "ADMIN");
        long orderId = orderAt(3, 20);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("START_DIAGNOSIS", 0, "{}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4101))
                .andExpect(jsonPath("$.data.allowedActions",
                        contains("SUBMIT_DIAGNOSIS", "ROLLBACK_STEP", "CANCEL_DIAGNOSING")));

        assertThat(statusOf(orderId)).isEqualTo(20);
        // 无第二条 event_type=1 流水（本来一行都没有）
        assertThat(countLogsByEventType(orderId, 1)).isZero();
    }

    @Test
    @DisplayName("M-ACT-25 终态写入：S70 上 QC_RETURN -> 400/4102 + allowedActions=[] + terminal=true")
    void shouldRejectReturnAtTerminal() throws Exception {
        String token = tokenOf(4, "ADMIN");
        long orderId = orderAt(4, 70);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("QC_RETURN", 0, "{\"qcCheckId\":1,\"reason\":\"不合格\"}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4102))
                .andExpect(jsonPath("$.data.terminal").value(true))
                .andExpect(jsonPath("$.data.allowedActions").isEmpty());

        assertThat(statusOf(orderId)).isEqualTo(70);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("M-ACT-26 取消后回退：S80 上 ROLLBACK_STEP -> 400/4102")
    void shouldRejectRollbackFromCancelled() throws Exception {
        String token = tokenOf(5, "ADMIN");
        long orderId = orderAt(5, 80);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("ROLLBACK_STEP", 0, "{\"reason\":\"操作失误\"}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4102))
                .andExpect(jsonPath("$.data.allowedActions").isEmpty());

        assertThat(statusOf(orderId)).isEqualTo(80);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("M-ACT-27 错 action 同起终点：S50 上 COMPLETE_REPAIR -> 400/4101 + allowedActions 三项")
    void shouldRejectForwardActionForReturnEdge() throws Exception {
        String token = tokenOf(6, "ADMIN");
        long orderId = orderAt(6, 50);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("COMPLETE_REPAIR", 0, "{}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4101))
                .andExpect(jsonPath("$.data.allowedActions",
                        contains("PASS_QC", "QC_RETURN", "ROLLBACK_STEP")));

        assertThat(statusOf(orderId)).isEqualTo(50);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("M-ACT-28a 缺 action -> 400/400（参数类，不得返回 4101）")
    void shouldRejectMissingActionAs400() throws Exception {
        String token = tokenOf(7, "ADMIN");
        long orderId = orderAt(7, 30);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        "{\"expectedVersion\":0,\"requestId\":\"req-oa-000007\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("M-ACT-28b 携带 targetStatus -> 400/400（参数类，不得返回 4101）")
    void shouldRejectTargetStatusAs400() throws Exception {
        String token = tokenOf(8, "ADMIN");
        long orderId = orderAt(8, 30);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        "{\"targetStatus\":40,\"expectedVersion\":0,\"requestId\":\"req-oa-000008\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("终态先于权限：TECH（无 qc:return）打 S70 的 QC_RETURN -> 400/4102 而不是 403")
    void shouldRejectTerminalStateBeforePermission() throws Exception {
        String token = tokenOf(9, "TECH");
        long orderId = orderAt(9, 70);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("QC_RETURN", 0, "{\"qcCheckId\":1,\"reason\":\"不合格\"}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4102));
        assertThat(statusOf(orderId)).isEqualTo(70);
    }

    @Test
    @DisplayName("边非法先于版本冲突：S10 上 PASS_QC + 过期 expectedVersion -> 400/4101 而不是 409/4106")
    void shouldRejectEdgeIllegalBeforeVersionConflict() throws Exception {
        String token = tokenOf(10, "ADMIN");
        long orderId = orderAt(10, 10);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("PASS_QC", 99, "{\"qcCheckId\":1}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(4101));

        assertThat(statusOf(orderId)).isEqualTo(10);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("权限不足仍是真实 403：CS（无 diagnosis:write）调 NFF_CLOSE -> 403")
    void shouldReturn403WhenMissingPermission() throws Exception {
        String token = tokenOf(11, "CS");
        long orderId = orderAt(11, 30);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("NFF_CLOSE", 0, "{\"diagnosisRevisionId\":1,\"approvalId\":1}")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogs(orderId)).isZero();
    }

    @Test
    @DisplayName("expectedVersion 过期（合法边）-> 409 + 4106 + data.currentVersion")
    void shouldRejectStaleExpectedVersion() throws Exception {
        String token = tokenOf(12, "TECH");
        long orderId = orderAt(12, 10);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        body("START_DIAGNOSIS", 7, "{}")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(4106))
                // 契约要求 409 的 data 带 currentVersion，前端据此刷新后重试
                .andExpect(jsonPath("$.data.currentVersion").value(0));

        assertThat(statusOf(orderId)).isEqualTo(10);
        assertThat(countLogs(orderId)).isZero();
    }
}
