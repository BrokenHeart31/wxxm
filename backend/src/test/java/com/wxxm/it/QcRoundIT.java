package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 质检轮次 + 退回再修再检的接口级验收（`T-P205`；契约 `docs/api/endpoints-qc-report.md §1`、
 * `endpoints-order.md §12` 的 `QC_RETURN` / `PASS_QC`）。
 *
 * <p>**本类要证明的核心一句话**：退回后第一轮的 `qc_check` 与全部 `qc_item` **原地不动**，
 * 第二轮是独立新行（`round_no=2`、明细 id 与第一轮不相交）——即"已提交轮次只读、不合格是事实记录"。
 *
 * <p>断言点：
 * <ol>
 *   <li>第一轮含 1 项 `FAIL` → `result=2 FAILED`（`result` 是派生值，不接受客户端输入）；</li>
 *   <li>`QC_RETURN` → 回到 `S40`，第一轮 `qc_check.result` 与 4 条 `qc_item` **逐行未变**；</li>
 *   <li>重新维修 → `COMPLETE_REPAIR` → 第二轮 `round_no=2` 独立成行、全 `PASS` → `result=1`；</li>
 *   <li>两轮 `qc_item` 的 `id` 集合**不相交**（没有 UPDATE 复用行）；</li>
 *   <li>`PASS_QC`（指定第二轮 id）→ `S60`；客户端传 `result` → `400`。</li>
 * </ol>
 */
class QcRoundIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_441_000L;
    private static final long BASE_CUSTOMER = 9_441_200L;
    private static final long BASE_DEVICE = 9_441_300L;
    private static final long BASE_ORDER = 9_441_400L;

    private String tokenOf(long seq, String role) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_qc_" + role.toLowerCase(Locale.ROOT) + "_" + seq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    private long orderAt(long seq, int status) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 质检客户" + seq, String.format("1394%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-QC-" + seq, java.time.LocalDate.now().minusMonths(3), 12, "JD");
        return createOrder(orderId, customerId, deviceId, BRANCH_MAIN, status, 0, 1, 3);
    }

    /** 4 项闭集（`CheckCodes`）：`APPEARANCE` / `FUNCTION` / `BATTERY` / `SCREEN`。 */
    private static String qcBody(boolean functionFails, String requestId) {
        String functionConclusion = functionFails ? "FAIL" : "PASS";
        String functionRemark = functionFails ? ",\"remark\":\"充电无反应\"" : "";
        return """
                {
                  "items": [
                    {"checkCode":"APPEARANCE","checkName":"外观","conclusion":"PASS"},
                    {"checkCode":"FUNCTION","checkName":"功能","conclusion":"%s"%s},
                    {"checkCode":"BATTERY","checkName":"电池","conclusion":"PASS"},
                    {"checkCode":"SCREEN","checkName":"屏幕","conclusion":"PASS"}
                  ],
                  "remark": "IT 质检轮次",
                  "requestId": "%s"
                }
                """.formatted(functionConclusion, functionRemark, requestId);
    }

    private static String actionBody(String action, int expectedVersion, String payload, String requestId) {
        return """
                {"action":"%s","expectedVersion":%d,"payload":%s,"requestId":"%s"}
                """.formatted(action, expectedVersion, payload, requestId);
    }

    private Set<Long> itemIdsOf(long qcCheckId) {
        return jdbc.queryForList("SELECT id FROM qc_item WHERE qc_check_id = ?", Long.class, qcCheckId)
                .stream().collect(Collectors.toSet());
    }

    @Test
    @DisplayName("质检不合格 -> QC_RETURN -> 再修 -> 第二轮通过 -> PASS_QC：第一轮结论不被改写")
    void shouldKeepFirstRoundImmutableAcrossReturnAndRepair() throws Exception {
        String mgr = tokenOf(1, "MGR");
        long orderId = orderAt(1, 50);

        // ---------------- 第一轮：FUNCTION 不合格 -> 2 FAILED
        MvcResult first = mvc.perform(postJson("/orders/" + orderId + "/qc", mgr, newIdemKey(),
                        qcBody(true, "req-qc-000001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.roundNo").value(1))
                .andExpect(jsonPath("$.data.result").value(2))
                .andExpect(jsonPath("$.data.resultLabel").value("FAILED"))
                .andExpect(jsonPath("$.data.failedItems[0].checkCode").value("FUNCTION"))
                .andExpect(jsonPath("$.data.failedItems[0].remark").value("充电无反应"))
                .andReturn();
        long firstRoundId = ((Number) body(first, "$.data.qcCheckId")).longValue();

        // 轮次头：result=2、inspector / checked_at 一次写全（ck_qc_checked）
        Integer firstResult = jdbc.queryForObject(
                "SELECT result FROM qc_check WHERE id = ?", Integer.class, firstRoundId);
        assertThat(firstResult).isEqualTo(2);
        Integer checkedNotNull = jdbc.queryForObject("""
                SELECT COUNT(*) FROM qc_check
                 WHERE id = ? AND inspector IS NOT NULL AND checked_at IS NOT NULL
                """, Integer.class, firstRoundId);
        assertThat(checkedNotNull).isEqualTo(1);
        assertThat(quantityOfRound(firstRoundId)).isEqualTo(4);
        Set<Long> firstItemIds = itemIdsOf(firstRoundId);
        assertThat(firstItemIds).hasSize(4);

        // ---------------- QC_RETURN：S50 -> S40，质检行不动
        int version = versionOf(orderId);
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("QC_RETURN", version,
                                "{\"qcCheckId\":" + firstRoundId + ",\"reason\":\"充电功能不合格\"}",
                                "req-qc-000002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(40));
        assertThat(statusOf(orderId)).isEqualTo(40);
        // 退回流水是 event_type=2
        assertThat(countLogsByEventType(orderId, 2)).isEqualTo(1);

        // **关键断言**：第一轮的 result 与明细行逐字未变
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, firstRoundId))
                .isEqualTo(2);
        assertThat(quantityOfRound(firstRoundId)).isEqualTo(4);
        assertThat(itemIdsOf(firstRoundId)).isEqualTo(firstItemIds);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM qc_item WHERE qc_check_id = ? AND conclusion = 2", Integer.class,
                firstRoundId)).isEqualTo(1);

        // ---------------- 重新维修：S40 -> S50
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("COMPLETE_REPAIR", versionOf(orderId),
                                "{\"repairNote\":\"更换充电排线后复测正常\"}", "req-qc-000003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusCode").value(50));

        // ---------------- 第二轮：全 PASS -> round_no=2、result=1
        MvcResult second = mvc.perform(postJson("/orders/" + orderId + "/qc", mgr, newIdemKey(),
                        qcBody(false, "req-qc-000004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.roundNo").value(2))
                .andExpect(jsonPath("$.data.result").value(1))
                .andExpect(jsonPath("$.data.resultLabel").value("PASSED"))
                .andExpect(jsonPath("$.data.failedItems").isEmpty())
                .andReturn();
        long secondRoundId = ((Number) body(second, "$.data.qcCheckId")).longValue();
        assertThat(secondRoundId).isNotEqualTo(firstRoundId);

        // 两轮独立成行，且明细 id 集合不相交（没有 UPDATE 复用行）
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qc_check WHERE order_id = ?", Integer.class, orderId))
                .isEqualTo(2);
        Set<Long> secondItemIds = itemIdsOf(secondRoundId);
        assertThat(secondItemIds).hasSize(4);
        assertThat(secondItemIds).doesNotContainAnyElementsOf(firstItemIds);
        // 第一轮仍未变
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, firstRoundId))
                .isEqualTo(2);

        // ---------------- PASS_QC（指定第二轮）-> S60
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("PASS_QC", versionOf(orderId),
                                "{\"qcCheckId\":" + secondRoundId + "}", "req-qc-000005")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(60));
        assertThat(statusOf(orderId)).isEqualTo(60);
    }

    @Test
    @DisplayName("S40 上提交质检 -> 200 + 4101（维修未完成）；S70 -> 200 + 4102（终态）")
    void shouldRejectQcOutsideS50() throws Exception {
        String mgr = tokenOf(2, "MGR");

        long repairing = orderAt(2, 40);
        mvc.perform(postJson("/orders/" + repairing + "/qc", mgr, newIdemKey(), qcBody(false, "req-qc-000011")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4101));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qc_check WHERE order_id = ?", Integer.class, repairing))
                .isZero();

        long delivered = orderAt(3, 70);
        mvc.perform(postJson("/orders/" + delivered + "/qc", mgr, newIdemKey(), qcBody(false, "req-qc-000012")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4102));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qc_check WHERE order_id = ?", Integer.class, delivered))
                .isZero();
    }

    @Test
    @DisplayName("缺必检项 -> 200 + 4103 + data.missingCodes[]")
    void shouldRejectMissingRequiredCheckCode() throws Exception {
        String mgr = tokenOf(3, "MGR");
        long orderId = orderAt(4, 50);

        String body = """
                {"items":[{"checkCode":"APPEARANCE","checkName":"外观","conclusion":"PASS"}],
                 "requestId":"req-qc-000021"}
                """;
        mvc.perform(postJson("/orders/" + orderId + "/qc", mgr, newIdemKey(), body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103))
                .andExpect(jsonPath("$.data.missingCodes[0]").value("FUNCTION"))
                .andExpect(jsonPath("$.data.missingCodes[1]").value("BATTERY"))
                .andExpect(jsonPath("$.data.missingCodes[2]").value("SCREEN"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qc_check WHERE order_id = ?", Integer.class, orderId))
                .isZero();
    }

    @Test
    @DisplayName("FAIL 缺 remark -> 400；客户端传 result -> 400（派生值不接受输入）")
    void shouldRejectInvalidQcPayload() throws Exception {
        String mgr = tokenOf(4, "MGR");
        long orderId = orderAt(5, 50);

        String failWithoutRemark = """
                {"items":[
                   {"checkCode":"APPEARANCE","checkName":"外观","conclusion":"PASS"},
                   {"checkCode":"FUNCTION","checkName":"功能","conclusion":"FAIL"},
                   {"checkCode":"BATTERY","checkName":"电池","conclusion":"PASS"},
                   {"checkCode":"SCREEN","checkName":"屏幕","conclusion":"PASS"}],
                 "requestId":"req-qc-000031"}
                """;
        mvc.perform(postJson("/orders/" + orderId + "/qc", mgr, newIdemKey(), failWithoutRemark))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        String withResult = """
                {"items":[
                   {"checkCode":"APPEARANCE","checkName":"外观","conclusion":"PASS"},
                   {"checkCode":"FUNCTION","checkName":"功能","conclusion":"PASS"},
                   {"checkCode":"BATTERY","checkName":"电池","conclusion":"PASS"},
                   {"checkCode":"SCREEN","checkName":"屏幕","conclusion":"PASS"}],
                 "result":1,
                 "requestId":"req-qc-000032"}
                """;
        mvc.perform(postJson("/orders/" + orderId + "/qc", mgr, newIdemKey(), withResult))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qc_check WHERE order_id = ?", Integer.class, orderId))
                .isZero();
    }

    @Test
    @DisplayName("无 qc:inspect 的 CS 角色 -> 403")
    void shouldRejectQcWithoutPermission() throws Exception {
        String cs = tokenOf(5, "CS");
        long orderId = orderAt(6, 50);
        mvc.perform(postJson("/orders/" + orderId + "/qc", cs, newIdemKey(), qcBody(false, "req-qc-000041")))
                .andExpect(status().isForbidden());
    }

    private int quantityOfRound(long qcCheckId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM qc_item WHERE qc_check_id = ?",
                Integer.class, qcCheckId);
        return count == null ? 0 : count;
    }

    // ================================================================ 待判定阻断过检（D-5）
    // 分两层测，层次不可混为一谈：
    //   ① 真实 API 链路：提交质检含 PENDING → 派生 result=0 → PASS_QC 被服务层拒（4103）
    //   ② 真实 MySQL 触发器：直接 UPDATE result=1 → trg_qc_check_bu 拒绝（绕过服务层也能被库拦住）
    // 独立复核指出此前只有 QcResultDeriverTest 断言了 label，两层都没测。

    /** 4 项中 FUNCTION 为待判定（`conclusion=PENDING`），其余合格。 */
    private static String qcBodyWithPending(String requestId) {
        return """
                {
                  "items": [
                    {"checkCode":"APPEARANCE","checkName":"外观","conclusion":"PASS"},
                    {"checkCode":"FUNCTION","checkName":"功能","conclusion":"PENDING"},
                    {"checkCode":"BATTERY","checkName":"电池","conclusion":"PASS"},
                    {"checkCode":"SCREEN","checkName":"屏幕","conclusion":"PASS"}
                  ],
                  "remark": "IT 待判定轮次",
                  "requestId": "%s"
                }
                """.formatted(requestId);
    }

    @Test
    @DisplayName("待判定项阻断过检（真实链路）：提交后派生 result=0，PASS_QC -> 4103，工单留 S50 且无过检流水")
    void shouldBlockPassQcWhenQcRoundHasPendingConclusion() throws Exception {
        String mgr = tokenOf(21, "MGR");
        long orderId = orderAt(21, 50);

        MvcResult submitted = mvc.perform(postJson("/orders/" + orderId + "/qc", mgr, newIdemKey(),
                        qcBodyWithPending("req-qc-pending-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.result").value(0))
                .andExpect(jsonPath("$.data.resultLabel").value("ONGOING"))
                .andExpect(jsonPath("$.data.pendingItems[0].checkCode").value("FUNCTION"))
                .andReturn();
        long qcId = ((Number) body(submitted, "$.data.qcCheckId")).longValue();

        // 存在待判定项 -> 轮次不是 PASSED -> 过检必须被拒（4103 业务前置不满足）
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("PASS_QC", versionOf(orderId), "{\"qcCheckId\":" + qcId + "}",
                                "req-qc-pending-2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));

        assertThat(statusOf(orderId)).as("工单必须留在 S50").isEqualTo(50);
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, qcId))
                .as("轮次结果保持 ONGOING").isZero();
        assertThat(countLogs(orderId)).as("被拒的过检不得留下任何状态流水").isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM qc_item WHERE qc_check_id = ? AND conclusion = 3", Long.class, qcId))
                .as("待判定项本身不得被改成合格").isEqualTo(1);
    }

    @Test
    @DisplayName("待判定项阻断过检（DB 触发器）：存在 conclusion=3 时 UPDATE result=1 被 trg_qc_check_bu 拒绝")
    void shouldBlockQcResultFlipToPassByDbTrigger() throws Exception {
        long orderId = orderAt(22, 50);

        // 轮次 1：ONGOING + 1 条待判定（触发器要拦的目标行）
        long pendingRound = 9_442_100L;
        jdbc.update("""
                INSERT INTO qc_check (id, order_id, round_no, result, created_by, updated_by)
                VALUES (?, ?, 1, 0, 'it', 'it')
                """, pendingRound, orderId);
        jdbc.update("""
                INSERT INTO qc_item (qc_check_id, check_code, check_name, expected, actual, conclusion,
                                     created_by, updated_by)
                VALUES (?, 'FUNCTION', '功能', '合格', '待复测', 3, 'it', 'it')
                """, pendingRound);
        jdbc.update("""
                INSERT INTO qc_item (qc_check_id, check_code, check_name, expected, actual, conclusion,
                                     created_by, updated_by)
                VALUES (?, 'APPEARANCE', '外观', '合格', '合格', 1, 'it', 'it')
                """, pendingRound);

        // 轮次 2：合法的 PASSED 轮次（用来证明"拒改一行不会污染另一行"）
        long passRound = 9_442_200L;
        jdbc.update("""
                INSERT INTO qc_check (id, order_id, round_no, result, inspector, checked_at, created_by, updated_by)
                VALUES (?, ?, 2, 1, 'it_qc', NOW(3), 'it', 'it')
                """, passRound, orderId);

        // 关键断言：绕过服务层直接改库，**数据库触发器必须真的执行并拒绝**
        assertThatThrownBy(() -> jdbc.update("UPDATE qc_check SET result = 1 WHERE id = ?", pendingRound))
                .as("trg_qc_check_bu 必须拦住『有待判定却置通过』")
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("cannot be PASS");

        // 拒绝后：目标行未被改动、另一轮次不受污染、工单状态与流水完整
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, pendingRound))
                .as("被拒的 UPDATE 不得部分生效").isZero();
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, passRound))
                .as("合法轮次不得被牵连").isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM qc_item WHERE qc_check_id = ? AND conclusion = 3", Long.class, pendingRound))
                .as("待判定明细不得被改写").isEqualTo(1);
        assertThat(statusOf(orderId)).isEqualTo(50);
        assertThat(countLogs(orderId)).isZero();
    }

    /** 仅用于断言"集合内容"的辅助（避免直接用 List 比较顺序）。 */
    @SuppressWarnings("unused")
    private static List<Long> sorted(Set<Long> ids) {
        return ids.stream().sorted().toList();
    }
}
