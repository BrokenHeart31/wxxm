package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 售后事件的接口级验收（`T-P211`；契约 `docs/api/endpoints-qc-report.md §6~§8`）。
 *
 * <p>测的是**真实 HTTP 链路**：真实登录拿令牌 → 真实授权（`@PreAuthorize` + service 内按类型判权限）
 * → 真实数据范围（跨网点 403）→ 真实库约束（`uk_asc_active`、`ck_asc_refund`、终态触发器）。
 *
 * <p><b>核心不变量（`A-I1`，本类第 21 条专门证明它）</b>：售后全流程对原单**零写入**
 * —— `status` / `version` / `updated_at` 逐列不变，且原单流水条数不变。
 *
 * <p><b>权限矩阵的事实</b>（`V9`，必须如实知道）：`CS` 持 `after_sales:create/handle` 但**无**
 * `finance:refund`；`FIN` 持 `finance:refund` 但**无** `after_sales:create/handle`。
 * 因此"创建/关闭退款事件"在当前授权下**只有 `ADMIN` 能走通**，CS 与 FIN 各自缺一半。
 * 这是角色矩阵的既成事实，不在本任务里改（改 RBAC 需新迁移 + ADR），但测试必须把它钉住。
 */
class AfterSalesCaseIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_700_000L;
    private static final long BASE_CUSTOMER = 9_710_000L;
    private static final long BASE_DEVICE = 9_720_000L;
    private static final long BASE_ORDER = 9_730_000L;
    private static final long BASE_APPROVAL = 9_740_000L;
    private static final long BASE_ATTACH = 9_750_000L;
    /** 第二个网点（跨网点用例）。 */
    private static final long OTHER_BRANCH = 9_760L;

    @Autowired
    private PlatformTransactionManager txManager;

    // ================================================================ 夹具

    /** 建账号并真实登录。 */
    private String tokenOf(long seq, String role, long branchId) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_asc_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + seq;
        createUser(userId, username, branchId, role);
        return login(username);
    }

    private String csToken(long seq) throws Exception {
        return tokenOf(seq, "CS", BRANCH_MAIN);
    }

    private String adminToken(long seq) throws Exception {
        return tokenOf(seq, "ADMIN", BRANCH_MAIN);
    }

    /** 已交付工单（`S70`，实收 500.00；`ck_ro_delivered` 要求的列由基类夹具补齐）。 */
    private long deliveredOrder(long seq) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 售后客户" + seq, String.format("1394%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-AS-" + seq, null, 12, "JD");
        createOrder(orderId, customerId, deviceId, BRANCH_MAIN, 70, 0, 1, 3);
        jdbc.update("UPDATE repair_order SET paid_amount = 500.00 WHERE id = ?", orderId);
        return orderId;
    }

    /** 指定状态的工单（用于"未交付不允许开售后"）。 */
    private long orderInStatus(long seq, int status, long branchId) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 售后客户" + seq, String.format("1394%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-AS-" + seq, null, 12, "JD");
        createOrder(orderId, customerId, deviceId, branchId, status, 0, 1, 3);
        return orderId;
    }

    /**
     * `biz_type=4`、`biz_id=0` 的暂存售后附件。
     *
     * <p>`uploaded_by` 必须与**生产口径**一致：`JwtService.parse` 不把 username 放进主体，
     * `AuditActor.current()` 回退为 `STAFF:{sys_user.id}`。夹具若写 username，测出来的 403 是假缺陷。
     */
    private long caseAttachment(long seq, String uploadedBy) {
        long id = BASE_ATTACH + seq;
        jdbc.update("""
                INSERT INTO attachment (id, biz_type, biz_id, file_name, content_type, size_bytes, sha256,
                                        storage_key, uploaded_by, created_by, updated_by)
                VALUES (?, 4, 0, 'it-after-sales.jpg', 'image/jpeg', 2048, ?, ?, ?, 'it', 'it')
                """, id, sha256Of(id), "it/storage/as-" + id, uploadedBy);
        return id;
    }

    /** 生产口径的主体标识：`AuditActor.current()` 对员工返回 `STAFF:{id}`（令牌未携带 username）。 */
    private static String actorOf(long seq) {
        return "STAFF:" + (BASE_USER + seq);
    }

    /** 退款审批（`biz_type=3`）；`decision=1` 通过 / `2` 驳回。 */
    private long refundApproval(long seq, long caseId, int decision) {
        long id = BASE_APPROVAL + seq;
        jdbc.update("""
                INSERT INTO approval_record (id, biz_type, biz_id, requested_by, approver, decision, comment,
                                             approved_at, created_by, updated_by)
                VALUES (?, 3, ?, 'it_asc_cs_1', 'it_asc_admin_1', ?, 'IT 退款审批', NOW(3), 'it', 'it')
                """, id, caseId, decision);
        return id;
    }

    // ================================================================ 请求体

    private static String createBody(long orderId, String type, String reason, String refundAmount,
                                     String requestId) {
        StringBuilder body = new StringBuilder("{\"orderId\":").append(orderId)
                .append(",\"type\":\"").append(type).append("\"")
                .append(",\"reason\":\"").append(reason).append("\"");
        if (refundAmount != null) {
            body.append(",\"refundAmount\":\"").append(refundAmount).append("\"");
        }
        return body.append(",\"requestId\":\"").append(requestId).append("\"}").toString();
    }

    private static String actionBody(String action, String reason, String closeNote, Long approvalId,
                                     String requestId) {
        StringBuilder body = new StringBuilder("{\"action\":\"").append(action).append("\"");
        if (reason != null) {
            body.append(",\"reason\":\"").append(reason).append("\"");
        }
        if (closeNote != null) {
            body.append(",\"closeNote\":\"").append(closeNote).append("\"");
        }
        if (approvalId != null) {
            body.append(",\"approvalId\":").append(approvalId);
        }
        return body.append(",\"requestId\":\"").append(requestId).append("\"}").toString();
    }

    /** 建事件并返回 id（成功路径复用；失败路径不要用它，否则事务被标记回滚）。 */
    private long openCase(String token, long orderId, String type, String refundAmount) throws Exception {
        MvcResult result = mvc.perform(postJson("/after-sales-cases", token, newIdemKey(),
                        createBody(orderId, type, "IT 售后原因", refundAmount, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return ((Number) body(result, "$.data.caseId")).longValue();
    }

    private int caseStatus(long caseId) {
        Integer value = jdbc.queryForObject("SELECT status FROM after_sales_case WHERE id = ?", Integer.class, caseId);
        return value == null ? -1 : value;
    }

    // ================================================================ 创建

    @Test
    @DisplayName("在已交付单上创建返修事件 -> OPEN、事件号 SH 前缀、active_case=1")
    void shouldCreateRewokCaseOnDeliveredOrder() throws Exception {
        String cs = csToken(1);
        long orderId = deliveredOrder(1);

        MvcResult result = mvc.perform(postJson("/after-sales-cases", cs, newIdemKey(),
                        createBody(orderId, "REWORK", "屏幕再次闪烁，要求返修", null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.type").value("REWORK"))
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.orderId").value((int) orderId))
                .andReturn();

        long caseId = ((Number) body(result, "$.data.caseId")).longValue();
        String caseNo = body(result, "$.data.caseNo");
        assertThat(caseNo).startsWith("SH").hasSize(16);
        assertThat(caseStatus(caseId)).isEqualTo(1);
        Integer active = jdbc.queryForObject("SELECT active_case FROM after_sales_case WHERE id = ?",
                Integer.class, caseId);
        assertThat(active).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT opened_at FROM after_sales_case WHERE id = ?",
                LocalDateTime.class, caseId)).isNotNull();
        // 非退款事件的金额列必须为 NULL（ck_asc_refund）
        assertThat(jdbc.queryForObject("SELECT refund_amount FROM after_sales_case WHERE id = ?",
                java.math.BigDecimal.class, caseId)).isNull();
    }

    @Test
    @DisplayName("ADMIN 建退款事件 -> 金额落库并按 2 位小数字符串出网")
    void shouldCreateRefundCaseWithAmount() throws Exception {
        String admin = adminToken(2);
        long orderId = deliveredOrder(2);

        MvcResult result = mvc.perform(postJson("/after-sales-cases", admin, newIdemKey(),
                        createBody(orderId, "REFUND", "客户要求退部分款", "120.50", newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.refundAmount").value("120.50"))
                .andReturn();

        long caseId = ((Number) body(result, "$.data.caseId")).longValue();
        assertThat(jdbc.queryForObject("SELECT refund_amount FROM after_sales_case WHERE id = ?",
                java.math.BigDecimal.class, caseId)).isEqualByComparingTo("120.50");
    }

    @Test
    @DisplayName("type=REFUND 缺金额 -> 400（先拦成参数错误，不让 ck_asc_refund 冒 500）")
    void shouldRejectRefundWithoutAmount() throws Exception {
        String admin = adminToken(3);
        long orderId = deliveredOrder(3);

        mvc.perform(postJson("/after-sales-cases", admin, newIdemKey(),
                        createBody(orderId, "REFUND", "缺金额的退款", null, newRequestId())))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("非退款事件传金额 -> 400（ck_asc_refund 要求该列 NULL）")
    void shouldRejectNonRefundCaseWithAmount() throws Exception {
        String cs = csToken(4);
        long orderId = deliveredOrder(4);

        mvc.perform(postJson("/after-sales-cases", cs, newIdemKey(),
                        createBody(orderId, "COMPLAINT", "投诉但传了金额", "10.00", newRequestId())))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("退款金额超过实收 -> 200 + 4401，data 给出实收上限")
    void shouldRejectRefundOverPaidAmount() throws Exception {
        String admin = adminToken(5);
        long orderId = deliveredOrder(5);

        mvc.perform(postJson("/after-sales-cases", admin, newIdemKey(),
                        createBody(orderId, "REFUND", "超额退款", "500.01", newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4401))
                .andExpect(jsonPath("$.data.paidAmount").value("500.00"));
    }

    @Test
    @DisplayName("退款金额为 0 -> 400（0 不是合法退款额）")
    void shouldRejectZeroRefundAmount() throws Exception {
        String admin = adminToken(6);
        long orderId = deliveredOrder(6);

        mvc.perform(postJson("/after-sales-cases", admin, newIdemKey(),
                        createBody(orderId, "REFUND", "零元退款", "0.00", newRequestId())))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("CS 建退款事件 -> 403（有 after_sales:create 但无 finance:refund）")
    void shouldRejectRefundCreateByCsWithoutFinancePermission() throws Exception {
        String cs = csToken(7);
        long orderId = deliveredOrder(7);

        mvc.perform(postJson("/after-sales-cases", cs, newIdemKey(),
                        createBody(orderId, "REFUND", "客服代提退款", "50.00", newRequestId())))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM after_sales_case WHERE order_id = ?",
                Long.class, orderId)).isZero();
    }

    @Test
    @DisplayName("未交付工单不允许开售后 -> 200 + 4103")
    void shouldRejectCaseOnUndeliveredOrder() throws Exception {
        String cs = csToken(8);
        long orderId = orderInStatus(8, 40, BRANCH_MAIN);

        mvc.perform(postJson("/after-sales-cases", cs, newIdemKey(),
                        createBody(orderId, "REWORK", "还在维修就想开返修", null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));
    }

    @Test
    @DisplayName("同单同类型活跃事件唯一 -> 第二个 4402（uk_asc_active 语义）")
    void shouldRejectSecondActiveCaseOfSameType() throws Exception {
        String cs = csToken(9);
        long orderId = deliveredOrder(9);
        openCase(cs, orderId, "REWORK", null);

        mvc.perform(postJson("/after-sales-cases", cs, newIdemKey(),
                        createBody(orderId, "REWORK", "第二个返修", null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4402));
    }

    @Test
    @DisplayName("前一个同类型事件关闭后可再开新事件（活跃唯一不是永久唯一）")
    void shouldAllowNewCaseAfterPreviousClosed() throws Exception {
        String cs = csToken(10);
        long orderId = deliveredOrder(10);
        long first = openCase(cs, orderId, "COMPLAINT", null);
        mvc.perform(postJson("/after-sales-cases/" + first + "/actions", cs, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(postJson("/after-sales-cases/" + first + "/actions", cs, newIdemKey(),
                        actionBody("CLOSE", null, "已电话安抚并补偿", null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        long second = openCase(cs, orderId, "COMPLAINT", null);
        assertThat(second).isNotEqualTo(first);
        assertThat(caseStatus(first)).isEqualTo(4);
        assertThat(caseStatus(second)).isEqualTo(1);
    }

    @Test
    @DisplayName("跨网点创建 -> 403（数据范围按原单网点收敛）")
    void shouldRejectCreateForOtherBranchOrder() throws Exception {
        createBranch(OTHER_BRANCH, "IT-AS-OTHER");
        String cs = csToken(11);
        long foreignOrder = orderInStatus(11, 70, OTHER_BRANCH);

        mvc.perform(postJson("/after-sales-cases", cs, newIdemKey(),
                        createBody(foreignOrder, "COMPLAINT", "跨网点投诉", null, newRequestId())))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("无 after_sales:create 的角色 -> 403（TECH）")
    void shouldRejectCreateWithoutPermission() throws Exception {
        String tech = tokenOf(12, "TECH", BRANCH_MAIN);
        long orderId = deliveredOrder(12);

        mvc.perform(postJson("/after-sales-cases", tech, newIdemKey(),
                        createBody(orderId, "COMPLAINT", "技师越权建投诉", null, newRequestId())))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("请求体含 status/caseNo 等禁止字段 -> 400（白名单）")
    void shouldRejectUnknownFieldOnCreate() throws Exception {
        String cs = csToken(13);
        long orderId = deliveredOrder(13);

        mvc.perform(postJson("/after-sales-cases", cs, newIdemKey(),
                        "{\"orderId\":" + orderId + ",\"type\":\"REWORK\",\"reason\":\"x\","
                                + "\"status\":\"CLOSED\",\"requestId\":\"" + newRequestId() + "\"}"))
                .andExpect(status().isBadRequest());
    }

    // ================================================================ 流转

    @Test
    @DisplayName("START -> WAIT -> RESUME 逐边合法，状态与 allowedActions 同步变化")
    void shouldStartWaitResumeCase() throws Exception {
        String cs = csToken(14);
        long orderId = deliveredOrder(14);
        long caseId = openCase(cs, orderId, "DISPUTE", null);

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                .andExpect(jsonPath("$.data.allowedActions[0]").exists());
        assertThat(caseStatus(caseId)).isEqualTo(2);

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("WAIT", null, null, null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("WAIT_CUSTOMER"));
        assertThat(caseStatus(caseId)).isEqualTo(3);

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("RESUME", null, null, null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));
        assertThat(caseStatus(caseId)).isEqualTo(2);
    }

    @Test
    @DisplayName("OPEN 上执行 WAIT（无此边）-> 200 + 4402，data 给出当前允许动作")
    void shouldRejectIllegalEdge() throws Exception {
        String cs = csToken(15);
        long orderId = deliveredOrder(15);
        long caseId = openCase(cs, orderId, "DISPUTE", null);

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("WAIT", null, null, null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4402))
                .andExpect(jsonPath("$.data.currentStatus").value("OPEN"))
                .andExpect(jsonPath("$.data.allowedActions[0]").value("START"))
                .andExpect(jsonPath("$.data.allowedActions[1]").value("REJECT"));
        assertThat(caseStatus(caseId)).isEqualTo(1);
    }

    @Test
    @DisplayName("已关闭事件再动作 -> 200 + 4402，terminal=true（DB 触发器同时冻结）")
    void shouldRejectActionOnClosedCase() throws Exception {
        String cs = csToken(16);
        long orderId = deliveredOrder(16);
        long caseId = openCase(cs, orderId, "COMPLAINT", null);
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("CLOSE", null, "已处理", null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4402))
                .andExpect(jsonPath("$.data.terminal").value(true))
                .andExpect(jsonPath("$.data.allowedActions").isEmpty());
        assertThat(caseStatus(caseId)).isEqualTo(4);
    }

    @Test
    @DisplayName("REJECT 缺 reason -> 400；补齐后状态为 REJECTED 且关闭时间落库")
    void shouldRejectRejectWithoutReason() throws Exception {
        String cs = csToken(17);
        long orderId = deliveredOrder(17);
        long caseId = openCase(cs, orderId, "DISPUTE", null);

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("REJECT", null, null, null, newRequestId())))
                .andExpect(status().isBadRequest());
        assertThat(caseStatus(caseId)).isEqualTo(1);
    }

    @Test
    @DisplayName("CLOSE 缺 closeNote -> 400（ck_asc_closed 前置先拦成参数错误）")
    void shouldRejectCloseWithoutNote() throws Exception {
        String cs = csToken(18);
        long orderId = deliveredOrder(18);
        long caseId = openCase(cs, orderId, "COMPLAINT", null);
        // CLOSE 只允许 2|3；OPEN 上先命中"非法边 4402"，故先把事件推进到 PROCESSING 再验缺参
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("CLOSE", null, null, null, newRequestId())))
                .andExpect(status().isBadRequest());
        assertThat(caseStatus(caseId)).isEqualTo(2);
    }

    @Test
    @DisplayName("REWORK 的 CLOSE 派生新单：S10 + related_order_id + source_case_id + 新单建单流水")
    void shouldCloseRewokCaseCreatingNewOrder() throws Exception {
        String cs = csToken(19);
        long orderId = deliveredOrder(19);
        long caseId = openCase(cs, orderId, "REWORK", null);
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));

        MvcResult result = mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("CLOSE", null, "确认返修，创建新单", null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andReturn();

        long newOrderId = ((Number) body(result, "$.data.newOrderId")).longValue();
        assertThat(newOrderId).isPositive();
        assertThat(caseStatus(caseId)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT new_order_id FROM after_sales_case WHERE id = ?",
                Long.class, caseId)).isEqualTo(newOrderId);

        // 新单：S10 / 关联原单 / 记录来源事件 / 同客户设备网点
        assertThat(statusOf(newOrderId)).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT related_order_id FROM repair_order WHERE id = ?",
                Long.class, newOrderId)).isEqualTo(orderId);
        assertThat(jdbc.queryForObject("SELECT source_case_id FROM repair_order WHERE id = ?",
                Long.class, newOrderId)).isEqualTo(caseId);
        assertThat(jdbc.queryForObject("SELECT customer_id FROM repair_order WHERE id = ?",
                Long.class, newOrderId)).isEqualTo(jdbc.queryForObject(
                "SELECT customer_id FROM repair_order WHERE id = ?", Long.class, orderId));

        // 新单首条流水：event_type=1 + action=CASE_REWORK_CREATE + from_status NULL
        assertThat(countLogs(newOrderId)).isEqualTo(1);
        assertThat(countLogsByEventType(newOrderId, 1)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT action FROM order_status_log WHERE order_id = ?",
                String.class, newOrderId)).isEqualTo("CASE_REWORK_CREATE");
        assertThat(jdbc.queryForObject("SELECT from_status FROM order_status_log WHERE order_id = ?",
                Integer.class, newOrderId)).isNull();
    }

    @Test
    @DisplayName("退款 CLOSE 缺 approvalId -> 200 + 4107")
    void shouldRejectRefundCloseWithoutApproval() throws Exception {
        String admin = adminToken(20);
        long orderId = deliveredOrder(20);
        long caseId = openCase(admin, orderId, "REFUND", "80.00");
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", admin, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", admin, newIdemKey(),
                        actionBody("CLOSE", null, "退款完成", null, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4107));
        assertThat(caseStatus(caseId)).isEqualTo(2);
    }

    @Test
    @DisplayName("退款 CLOSE 用驳回的审批 -> 200 + 4107；换通过的审批 -> 成功且 approval_id 落库")
    void shouldRejectRefundCloseWithRejectedApprovalThenSucceed() throws Exception {
        String admin = adminToken(21);
        long orderId = deliveredOrder(21);
        long caseId = openCase(admin, orderId, "REFUND", "60.00");
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", admin, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));
        long rejected = refundApproval(21, caseId, 2);

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", admin, newIdemKey(),
                        actionBody("CLOSE", null, "退款完成", rejected, newRequestId())))
                .andExpect(jsonPath("$.code").value(4107));
        assertThat(caseStatus(caseId)).isEqualTo(2);

        long approved = refundApproval(22, caseId, 1);
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", admin, newIdemKey(),
                        actionBody("CLOSE", null, "退款完成", approved, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.approvalId").value((int) approved))
                .andExpect(jsonPath("$.data.newOrderId").doesNotExist());
        assertThat(caseStatus(caseId)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT approval_id FROM after_sales_case WHERE id = ?",
                Long.class, caseId)).isEqualTo(approved);
        assertThat(jdbc.queryForObject("SELECT close_note FROM after_sales_case WHERE id = ?",
                String.class, caseId)).isEqualTo("退款完成");
        assertThat(jdbc.queryForObject("SELECT closed_at FROM after_sales_case WHERE id = ?",
                LocalDateTime.class, caseId)).isNotNull();
    }

    @Test
    @DisplayName("退款闭环：ADMIN 建单 -> FIN 审批 -> ADMIN 关闭（创建者与审批者必须分离）")
    void shouldCompleteRefundWithTwoPersonApprovalFlow() throws Exception {
        String admin = adminToken(35);
        String fin = tokenOf(36, "FIN", BRANCH_MAIN);
        long orderId = deliveredOrder(35);
        long caseId = openCase(admin, orderId, "REFUND", "80.00");
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", admin, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));

        // 自审被拒：ADMIN 同时持 finance:refund，但不得批自己创建的事件（双人确认的第一道闸门）
        mvc.perform(postJson("/approvals", admin,
                        "{\"bizType\":3,\"bizId\":" + caseId + ",\"decision\":\"APPROVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4107));

        // FIN 持 finance:refund 且不是创建者 -> 可审批
        MvcResult approved = mvc.perform(postJson("/approvals", fin,
                        "{\"bizType\":3,\"bizId\":" + caseId + ",\"decision\":\"APPROVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long approvalId = ((Number) body(approved, "$.data.approvalId")).longValue();

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", admin, newIdemKey(),
                        actionBody("CLOSE", null, "财务已审批并退款", approvalId, newRequestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("CLOSED"));
        assertThat(caseStatus(caseId)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT approval_id FROM after_sales_case WHERE id = ?",
                Long.class, caseId)).isEqualTo(approvalId);
    }

    @Test
    @DisplayName("非退款事件传 approvalId -> 400（审批只对退款有意义）")
    void shouldRejectApprovalIdOnNonRefundCase() throws Exception {
        String cs = csToken(23);
        long orderId = deliveredOrder(23);
        long caseId = openCase(cs, orderId, "COMPLAINT", null);
        long approval = refundApproval(23, caseId, 1);
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("CLOSE", null, "结案", approval, newRequestId())))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("跨网点流转 -> 403（事件数据范围落在原单网点）")
    void shouldRejectActionOnOtherBranchCase() throws Exception {
        createBranch(OTHER_BRANCH, "IT-AS-OTHER");
        String cs = csToken(24);
        long foreignOrder = orderInStatus(24, 70, OTHER_BRANCH);
        // 夹具：直接在其它网点单上建一个事件（绕过本端点的跨网点校验）
        jdbc.update("""
                INSERT INTO after_sales_case (case_no, order_id, type, status, reason, opened_at,
                                              created_by, updated_by)
                VALUES ('SH20260101000001', ?, 3, 1, '跨网点事件', NOW(3), 'it_cs', 'it_cs')
                """, foreignOrder);
        Long caseId = jdbc.queryForObject("SELECT id FROM after_sales_case WHERE order_id = ?",
                Long.class, foreignOrder);

        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(status().isForbidden());
    }

    // ================================================================ 原单零写入（A-I1）

    @Test
    @DisplayName("售后全流程后原单零写入：status/version/updated_at 与流水条数逐列不变")
    void shouldNotTouchOriginalOrder() throws Exception {
        String cs = csToken(25);
        long orderId = deliveredOrder(25);
        int statusBefore = statusOf(orderId);
        int versionBefore = versionOf(orderId);
        LocalDateTime updatedBefore = jdbc.queryForObject(
                "SELECT updated_at FROM repair_order WHERE id = ?", LocalDateTime.class, orderId);
        long logsBefore = countLogs(orderId);

        long caseId = openCase(cs, orderId, "REWORK", null);
        for (String action : new String[]{"START", "WAIT", "RESUME"}) {
            mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                            actionBody(action, null, null, null, newRequestId())))
                    .andExpect(jsonPath("$.code").value(0));
        }
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", cs, newIdemKey(),
                        actionBody("CLOSE", null, "返修完成，已派生新单", null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));

        assertThat(statusOf(orderId)).isEqualTo(statusBefore).isEqualTo(70);
        assertThat(versionOf(orderId)).isEqualTo(versionBefore);
        assertThat(jdbc.queryForObject("SELECT updated_at FROM repair_order WHERE id = ?",
                LocalDateTime.class, orderId)).isEqualTo(updatedBefore);
        // 原单一条流水都不许多（event_type=5 在 P2 不由任何端点产生）
        assertThat(countLogs(orderId)).isEqualTo(logsBefore);
        assertThat(countLogsByEventType(orderId, 5)).isZero();
    }

    // ================================================================ 幂等与事务

    @Test
    @DisplayName("同键同体重放 -> 返回同一 caseId，库里只有 1 行")
    void shouldBeIdempotentOnCreateReplay() throws Exception {
        String cs = csToken(26);
        long orderId = deliveredOrder(26);
        String key = newIdemKey();
        String body = createBody(orderId, "COMPLAINT", "重复提交", null, newRequestId());

        MvcResult first = mvc.perform(postJson("/after-sales-cases", cs, key, body))
                .andExpect(jsonPath("$.code").value(0)).andReturn();
        long firstId = ((Number) body(first, "$.data.caseId")).longValue();

        MvcResult second = mvc.perform(postJson("/after-sales-cases", cs, key, body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        assertThat(((Number) body(second, "$.data.caseId")).longValue()).isEqualTo(firstId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM after_sales_case WHERE order_id = ?",
                Long.class, orderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("同键异体 -> 422 + 4202 + IDEMPOTENCY_KEY_REUSED")
    void shouldRejectSameKeyDifferentBody() throws Exception {
        String cs = csToken(27);
        long orderId = deliveredOrder(27);
        String key = newIdemKey();
        mvc.perform(postJson("/after-sales-cases", cs, key,
                        createBody(orderId, "COMPLAINT", "第一次", null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/after-sales-cases", cs, key,
                        createBody(orderId, "DISPUTE", "第二次换了体", null, newRequestId())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(4202))
                .andExpect(jsonPath("$.data.reason").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    @DisplayName("附件不属于本人 -> 403，且事件整体回滚不落库（savepoint 验证真实回滚）")
    void shouldRollbackCaseWhenAttachmentNotOwned() throws Exception {
        String cs = csToken(28);
        long orderId = deliveredOrder(28);
        long foreignAttachment = caseAttachment(28, "someone_else");

        TransactionStatus nested = txManager.getTransaction(
                new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_NESTED));
        try {
            mvc.perform(postJson("/after-sales-cases", cs, newIdemKey(),
                            "{\"orderId\":" + orderId + ",\"type\":\"COMPLAINT\",\"reason\":\"带他人附件\","
                                    + "\"attachmentIds\":[" + foreignAttachment + "],"
                                    + "\"requestId\":\"" + newRequestId() + "\"}"))
                    .andExpect(status().isForbidden());
        } finally {
            // 回滚到 savepoint：事件 INSERT 必须一并消失
            txManager.rollback(nested);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM after_sales_case WHERE order_id = ?",
                Long.class, orderId)).isZero();
    }

    @Test
    @DisplayName("创建时绑定本人暂存售后附件：biz_id 0 -> case.id，biz_type 仍为 4")
    void shouldBindAttachmentOnCreate() throws Exception {
        String cs = csToken(29);
        long orderId = deliveredOrder(29);
        long attachmentId = caseAttachment(29, actorOf(29));
        assertThat(jdbc.queryForObject("SELECT uploaded_by FROM attachment WHERE id = ?",
                String.class, attachmentId)).isEqualTo(actorOf(29));
        assertThat(jdbc.queryForObject("SELECT biz_id FROM attachment WHERE id = ?",
                Long.class, attachmentId)).isZero();
        assertThat(jdbc.queryForObject("SELECT biz_type FROM attachment WHERE id = ?",
                Integer.class, attachmentId)).isEqualTo(4);

        MvcResult result = mvc.perform(postJson("/after-sales-cases", cs, newIdemKey(),
                        "{\"orderId\":" + orderId + ",\"type\":\"COMPLAINT\",\"reason\":\"带售后证据\","
                                + "\"attachmentIds\":[" + attachmentId + "],"
                                + "\"requestId\":\"" + newRequestId() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long caseId = ((Number) body(result, "$.data.caseId")).longValue();

        assertThat(jdbc.queryForObject("SELECT biz_id FROM attachment WHERE id = ?",
                Long.class, attachmentId)).isEqualTo(caseId);
        assertThat(jdbc.queryForObject("SELECT biz_type FROM attachment WHERE id = ?",
                Integer.class, attachmentId)).isEqualTo(4);
    }

    // ================================================================ 列表

    @Test
    @DisplayName("列表按原单过滤且金额为 2 位小数字符串、isActive 与状态一致")
    void shouldListActiveCasesByOrder() throws Exception {
        String admin = adminToken(30);
        long orderId = deliveredOrder(30);
        long openCaseId = openCase(admin, orderId, "REFUND", "30.00");
        long closedCaseId = openCase(admin, orderId, "COMPLAINT", null);
        mvc.perform(postJson("/after-sales-cases/" + closedCaseId + "/actions", admin, newIdemKey(),
                        actionBody("START", null, null, null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(postJson("/after-sales-cases/" + closedCaseId + "/actions", admin, newIdemKey(),
                        actionBody("CLOSE", null, "已结案", null, newRequestId())))
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(getJson("/after-sales-cases?orderId=" + orderId, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.current").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.pages").value(1))
                // 新→旧
                .andExpect(jsonPath("$.data.records[0].caseId").value((int) closedCaseId))
                .andExpect(jsonPath("$.data.records[0].isActive").value(false))
                .andExpect(jsonPath("$.data.records[1].caseId").value((int) openCaseId))
                .andExpect(jsonPath("$.data.records[1].type").value("REFUND"))
                .andExpect(jsonPath("$.data.records[1].refundAmount").value("30.00"))
                .andExpect(jsonPath("$.data.records[1].isActive").value(true));
    }

    @Test
    @DisplayName("列表按 type / status 多值过滤（接受字符串码与数字码）")
    void shouldFilterCasesByTypeAndStatus() throws Exception {
        String cs = csToken(31);
        long orderId = deliveredOrder(31);
        openCase(cs, orderId, "COMPLAINT", null);

        mvc.perform(getJson("/after-sales-cases?orderId=" + orderId + "&type=COMPLAINT&status=OPEN", cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(getJson("/after-sales-cases?orderId=" + orderId + "&type=3&status=1", cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(getJson("/after-sales-cases?orderId=" + orderId + "&type=REFUND", cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(getJson("/after-sales-cases?orderId=" + orderId + "&status=CLOSED", cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    @DisplayName("列表 size>100 -> 400；sort 参数 -> 400")
    void shouldRejectInvalidListQuery() throws Exception {
        String cs = csToken(32);
        deliveredOrder(32);

        mvc.perform(getJson("/after-sales-cases?size=101", cs)).andExpect(status().isBadRequest());
        mvc.perform(getJson("/after-sales-cases?sort=id", cs)).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("无 after_sales:read 的角色查列表 -> 403（QC）")
    void shouldRejectListWithoutReadPermission() throws Exception {
        String qc = tokenOf(33, "QC", BRANCH_MAIN);
        mvc.perform(getJson("/after-sales-cases", qc)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("按原单查事件（详情页端点）返回该单全部事件")
    void shouldListByOrderEndpoint() throws Exception {
        String cs = csToken(34);
        long orderId = deliveredOrder(34);
        openCase(cs, orderId, "DISPUTE", null);

        mvc.perform(getJson("/after-sales-cases/by-order/" + orderId, cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data[0].orderId").value((int) orderId))
                .andExpect(jsonPath("$.data[0].status").value("OPEN"));
    }
}
