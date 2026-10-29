package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P2 门禁的四个独立缺口（`T-P215`）：
 * <ol>
 *   <li>**`T-P108b` 层 3 鉴权**：`shouldAllowTechSubmitDiagnosis` 在**真实端点**上的版本
 *       ——此前只做到 DB 层/Mock 层，从未验过"技师调真实 `/orders/{id}/diagnoses` 能不能过、客服会不会被拒"；</li>
 *   <li>**`T-P209` 报价版本化**：新建报价时旧 `SENT` 必须被取代（`6 SUPERSEDED` + `void_reason=5`），
 *       且 `uk_qv_active` 保证同一单同时只有 1 个活跃版本；</li>
 *   <li>**`T-P213` 诊断修订**：实质性变更（`faultType`/`result`/`suggestedAction`/`partsPlanJson`）
 *       同事务作废报价；只改 `symptom` 属非实质，报价不得被动；</li>
 *   <li>**报告终态**：已签发报告的 `snapshot_json` 改动必须被触发器拒绝（`4102` 的实现层）。</li>
 * </ol>
 */
class P2GateIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_800_100L;
    private static final long BASE_CUSTOMER = 9_810_000L;
    private static final long BASE_DEVICE = 9_820_000L;
    private static final long BASE_ORDER = 9_830_000L;
    private static final long BASE_QUOTE = 9_840_000L;
    private static final long BASE_REPORT = 9_850_000L;
    private static final long BASE_DIAG = 9_860_000L;

    private String tokenOf(long seq, String role) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_gate_" + role.toLowerCase(Locale.ROOT) + "_" + seq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    private long orderAt(long seq, int status, int warrantyStatus, int quoteStatus) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 门禁客户" + seq, String.format("1398%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-GATE-" + seq,
                java.time.LocalDate.now().minusMonths(2), 12, "JD");
        return createOrder(orderId, customerId, deviceId, BRANCH_MAIN, status, 0, warrantyStatus, quoteStatus);
    }

    private long quote(long seq, long orderId, int status) {
        long id = BASE_QUOTE + seq;
        jdbc.update("""
                INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                                           tax_rate, snapshot_json, snapshot_hash, confirmed_by, confirmed_at,
                                           sent_at, created_by, updated_by)
                VALUES (?, ?, 1, ?, 100.00, 13.00, 113.00, 0.1300, '{}', ?,
                        IF(? = 3, 'it_cs', NULL), IF(? = 3, NOW(3), NULL), IF(? = 2, NOW(3), NULL),
                        'it_cs', 'it_cs')
                """, id, orderId, status, "a".repeat(64), status, status, status);
        jdbc.update("UPDATE repair_order SET current_quote_version_id = ? WHERE id = ?", id, orderId);
        return id;
    }

    private long diagnosis(long seq, long orderId, String faultType, int result) {
        return createDiagnosisRevision(BASE_DIAG + seq, orderId, 1, faultType, result, false, "it_tech");
    }

    // ================================================================ T-P108b 层 3

    @Test
    @DisplayName("T-P108b 层 3：TECH 调真实 POST /orders/{id}/diagnoses -> 200/0，诊断落库并回写指针")
    void shouldAllowTechSubmitDiagnosisOverRealEndpoint() throws Exception {
        String tech = tokenOf(1, "TECH");
        long orderId = orderAt(1, 20, 1, 0);

        MvcResult result = mvc.perform(postJson("/orders/" + orderId + "/diagnoses", tech, newIdemKey(), """
                        {"faultType":"POWER","result":"REPAIRABLE","symptom":"不开机",
                         "rootCause":"电源键卡死","suggestedAction":"更换电源键","qcRequired":true,
                         "requestId":"req-gate-108b"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();

        long revisionId = ((Number) body(result, "$.data.revisionId")).longValue();
        assertThat(jdbc.queryForObject("SELECT order_id FROM diagnosis_revision WHERE id = ?",
                Long.class, revisionId)).isEqualTo(orderId);
        assertThat(jdbc.queryForObject("SELECT current_diagnosis_revision_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isEqualTo(revisionId);
    }

    @Test
    @DisplayName("T-P108b 层 3：CS（无 diagnosis:write）调同一端点 -> 真实 403，且无诊断落库")
    void shouldRejectDiagnosisSubmitWithoutDiagnosisWritePermission() throws Exception {
        String cs = tokenOf(2, "CS");
        long orderId = orderAt(2, 20, 1, 0);

        mvc.perform(postJson("/orders/" + orderId + "/diagnoses", cs, newIdemKey(), """
                        {"faultType":"POWER","result":"REPAIRABLE","suggestedAction":"换件",
                         "requestId":"req-gate-108bx"}
                        """))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM diagnosis_revision WHERE order_id = ?",
                Long.class, orderId)).isZero();
    }

    // ================================================================ T-P209 报价版本化

    @Test
    @DisplayName("T-P209：S30 新建报价取代旧 SENT -> 旧版 6/void_reason=5，新版草稿 supersedes 指向旧版")
    void shouldSupersedePreviousSentQuoteWhenCreatingNewVersion() throws Exception {
        String cs = tokenOf(3, "CS");
        long orderId = orderAt(3, 30, 1, 2);
        long oldQuoteId = quote(3, orderId, 2);
        int version = versionOf(orderId);

        MvcResult result = mvc.perform(postJson("/orders/" + orderId + "/quotes", cs, newIdemKey(), """
                        {"items":[{"itemType":1,"name":"更换电源键","unit":"个",
                                   "unitPrice":"100.00","qty":"1.00"}],
                         "taxRate":0.13,"expectedVersion":%d,"requestId":"req-gate-p209"}
                        """.formatted(version)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long newQuoteId = ((Number) body(result, "$.data.versionId")).longValue();

        assertThat(newQuoteId).isNotEqualTo(oldQuoteId);
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?",
                Integer.class, oldQuoteId)).as("旧 SENT 必须被取代").isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT void_reason FROM quote_version WHERE id = ?",
                Integer.class, oldQuoteId)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?",
                Integer.class, newQuoteId)).as("新版本是草稿").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT supersedes_version_id FROM quote_version WHERE id = ?",
                Long.class, newQuoteId)).isEqualTo(oldQuoteId);
        // uk_qv_active：同一单同时只能有 1 个活跃（DRAFT/SENT）
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote_version WHERE order_id = ? AND active_flag = 1",
                Long.class, orderId)).as("活跃版本唯一").isEqualTo(1);
    }

    // ================================================================ T-P213 诊断修订

    @Test
    @DisplayName("T-P213：实质变更（result 改变）同事务作废报价（5/void_reason=2 + 清指针 + quote_status=1）")
    void shouldVoidActiveQuoteOnMaterialChangeDiagnosis() throws Exception {
        String tech = tokenOf(4, "TECH");
        long orderId = orderAt(4, 20, 1, 2);
        diagnosis(4, orderId, "POWER", 1);
        // 实质性变更只作废"SENT/CONFIRMED"的报价（草稿由新建时的覆盖语义处理，见 DiagnosisService）
        long quoteId = quote(4, orderId, 2);

        mvc.perform(postJson("/orders/" + orderId + "/diagnoses", tech, newIdemKey(), """
                        {"faultType":"POWER","result":"UNREPAIRABLE","suggestedAction":"建议报废",
                         "changeSummary":"拆机后发现主板短路","requestId":"req-gate-p213"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(jdbc.queryForObject(
                "SELECT material_change FROM diagnosis_revision WHERE order_id = ? ORDER BY id DESC LIMIT 1",
                Integer.class, orderId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?",
                Integer.class, quoteId)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT void_reason FROM quote_version WHERE id = ?",
                Integer.class, quoteId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT current_quote_version_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).as("作废后必须清指针").isNull();
        assertThat(jdbc.queryForObject("SELECT quote_status FROM repair_order WHERE id = ?",
                Integer.class, orderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("T-P213：只改 symptom 属非实质 -> material_change=0，报价保持草稿不被作废")
    void shouldKeepQuoteOnNonMaterialDiagnosisEdit() throws Exception {
        String tech = tokenOf(5, "TECH");
        long orderId = orderAt(5, 20, 1, 2);
        diagnosis(5, orderId, "POWER", 1);
        long quoteId = quote(5, orderId, 1);

        mvc.perform(postJson("/orders/" + orderId + "/diagnoses", tech, newIdemKey(), """
                        {"faultType":"POWER","result":"REPAIRABLE","suggestedAction":"IT 建议处置",
                         "symptom":"补充描述：按压时有异响","requestId":"req-gate-p213b"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertThat(jdbc.queryForObject(
                "SELECT material_change FROM diagnosis_revision WHERE order_id = ? ORDER BY id DESC LIMIT 1",
                Integer.class, orderId)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?",
                Integer.class, quoteId)).as("非实质更正不得动报价").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT current_quote_version_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isEqualTo(quoteId);
    }

    // ================================================================ ADR-0059 只读补口

    @Test
    @DisplayName("ADR-0059：详情 qcRounds 暴露 qcCheckId，且该 id 可直接用于 PASS_QC（R37 质检侧闭环）")
    void shouldExposeQcCheckIdUsableByPassQc() throws Exception {
        String admin = tokenOf(7, "ADMIN");
        long orderId = orderAt(7, 50, 1, 3);

        MvcResult qc = mvc.perform(postJson("/orders/" + orderId + "/qc", admin, newIdemKey(), """
                        {"items":[
                           {"checkCode":"APPEARANCE","checkName":"外观","conclusion":"PASS"},
                           {"checkCode":"FUNCTION","checkName":"功能","conclusion":"PASS"},
                           {"checkCode":"BATTERY","checkName":"电池","conclusion":"PASS"},
                           {"checkCode":"SCREEN","checkName":"屏幕","conclusion":"PASS"}],
                         "requestId":"req-gate-0059"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long qcCheckId = ((Number) body(qc, "$.data.qcCheckId")).longValue();

        // 关键：刷新详情后仍能拿到 id（此前只有 roundNo，刷新即丢）
        MvcResult detail = mvc.perform(getJson("/orders/" + orderId, admin)).andReturn();
        assertThat(((Number) body(detail, "$.data.qcRounds[0].qcCheckId")).longValue()).isEqualTo(qcCheckId);
        assertThat(((Number) body(detail, "$.data.qcRounds[0].roundNo")).intValue()).isEqualTo(1);

        // 用"从详情拿到的 id"直接过质检，证明这个字段真的可用而不是摆设
        mvc.perform(postJson("/orders/" + orderId + "/actions", admin, newIdemKey(), """
                        {"action":"PASS_QC","expectedVersion":%d,
                         "payload":{"qcCheckId":%d},"requestId":"req-gate-0059b"}
                        """.formatted(versionOf(orderId), qcCheckId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(60));
        assertThat(statusOf(orderId)).isEqualTo(60);
    }

    // ================================================================ 报告终态

    @Test
    @DisplayName("已签发报告的 snapshot_json 改动被触发器拒绝（报告不随数据变，A-I5/ADR-0036）")
    void shouldRejectUpdateOnIssuedReport() {
        long orderId = orderAt(6, 70, 1, 3);
        long reportId = BASE_REPORT + 6;
        jdbc.update("""
                INSERT INTO report_version (id, report_no, order_id, version_no, status, template_code,
                                            template_version, snapshot_json, content_hash, generated_by,
                                            generated_at, issued_by, issued_at, created_by, updated_by)
                VALUES (?, ?, ?, 1, 2, 'NORMAL', 'v1', '{"a":1}', ?, 'it', NOW(3), 'it_mgr', NOW(3), 'it', 'it')
                """, reportId, String.format("WG%014d", reportId), orderId, "f".repeat(64));

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE report_version SET snapshot_json = '{\"a\":2}' WHERE id = ?", reportId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("IMMUTABLE");
        assertThat(jdbc.queryForObject("SELECT snapshot_json FROM report_version WHERE id = ?",
                String.class, reportId)).contains("\"a\": 1");
    }
}
