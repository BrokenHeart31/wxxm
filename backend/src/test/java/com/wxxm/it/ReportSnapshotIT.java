package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 报告快照不可变性的接口级验收（`T-P212`；契约 `docs/api/endpoints-qc-report.md §2`~`§5`、
 * `07 §4.5 R-I2/R-I4`）。
 *
 * <p>**本类要证明的核心一句话**：`S60` 生成报告 → 签发后**变更源数据**（新增一版诊断 + 改 `repair_note`），
 * 同一份报告的 `snapshot_json` 仍逐字节不变、`content_hash` 不变、`version_no` 不变；
 * 重出报告得到 `version_no+1` 且 `supersedes_version_id` 指旧版，旧版保持"已签发"可分别取到。
 *
 * <p>断言点：
 * <ol>
 *   <li>草稿：三列追溯（诊断/报价/质检）全部落库，`contentHash` 为 64 位小写 hex；</li>
 *   <li>源数据变更后同一报告 `GET` 仍是签发时快照（`repairNote` 是旧值）——`R-I4`；</li>
 *   <li>签发 `1→2` 后重复签发 → `200` + `4102`（不是 500）；</li>
 *   <li>重出版本：`version_no` 差 1、`supersedes_version_id` 指旧版，旧版 `status` 仍为 2；</li>
 *   <li>`GET /reports/{id}/content` 返回 `text/html` + `inline` + `X-Report-Status`。</li>
 * </ol>
 */
class ReportSnapshotIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_451_000L;
    private static final long BASE_CUSTOMER = 9_451_200L;
    private static final long BASE_DEVICE = 9_451_300L;
    private static final long BASE_ORDER = 9_451_400L;
    private static final long BASE_QUOTE = 9_451_500L;
    private static final long BASE_QC = 9_451_600L;
    private static final long BASE_REVISION = 9_451_700L;

    private String tokenOf(long seq, String role) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_rs_" + role.toLowerCase(Locale.ROOT) + "_" + seq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    /**
     * 造一张 `S60` 且"诊断 + 通过质检"齐备的工单；`withConfirmedQuote=false` 用于构造"缺已确认报价"场景。
     */
    private long readyOrderAt(long seq, boolean withConfirmedQuote) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 报告客户" + seq, String.format("1395%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-RS-" + seq, java.time.LocalDate.now().minusMonths(3), 12, "JD");
        createOrder(orderId, customerId, deviceId, BRANCH_MAIN, 60, 0, 1, withConfirmedQuote ? 3 : 0);
        // 诊断版本（同时把 current_diagnosis_revision_id 指到它）
        createDiagnosisRevision(BASE_REVISION + seq, orderId, 1, "POWER", 1, true, "it_rs_mgr_1");
        if (withConfirmedQuote) {
            // 已确认报价（status=3 必须同时有 confirmed_by/at，ck_qv_confirmed）
            long quoteId = BASE_QUOTE + seq;
            jdbc.update("""
                    INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount, amount_gross,
                                               tax_rate, discount_pct, discount_amount, snapshot_json, snapshot_hash,
                                               confirmed_by, confirmed_at, created_by, updated_by)
                    VALUES (?, ?, 1, 3, 100.00, 13.00, 113.00, 0.1300, 0.00, 0.00, '{}', ?, 'it', NOW(3), 'it', 'it')
                    """, quoteId, orderId, sha256Of(quoteId));
            jdbc.update("""
                    UPDATE repair_order SET current_quote_version_id = ?, version = version + 1,
                                           updated_by = 'it', updated_at = NOW(3) WHERE id = ?
                    """, quoteId, orderId);
        }
        // 通过质检的轮次 + 4 条明细
        long qcId = BASE_QC + seq;
        jdbc.update("""
                INSERT INTO qc_check (id, order_id, round_no, result, inspector, checked_at, remark,
                                      created_by, updated_by)
                VALUES (?, ?, 1, 1, 'it_qc', NOW(3), 'IT 首轮合格', 'it', 'it')
                """, qcId, orderId);
        insertQcItems(qcId);
        return orderId;
    }

    private long readyOrderAt(long seq) {
        return readyOrderAt(seq, true);
    }

    private void insertQcItems(long qcId) {
        String[] codes = {"APPEARANCE", "FUNCTION", "BATTERY", "SCREEN"};
        String[] names = {"外观", "功能", "电池", "屏幕"};
        for (int i = 0; i < codes.length; i++) {
            jdbc.update("""
                    INSERT INTO qc_item (qc_check_id, check_code, check_name, expected, actual, conclusion,
                                         created_by, updated_by)
                    VALUES (?, ?, ?, '合格', '合格', 1, 'it', 'it')
                    """, qcId, codes[i], names[i]);
        }
    }

    private String generateMvc(String cs, long orderId, String idemKey, String requestId) throws Exception {
        String body = """
                {"expectedVersion":%d,"requestId":"%s"}
                """.formatted(versionOf(orderId), requestId);
        MvcResult result = mvc.perform(postJson("/orders/" + orderId + "/reports", cs, idemKey, body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("生成草稿 -> 源数据变更不影响已签发快照 -> 重出版本 version_no+1")
    void shouldFreezeSnapshotAndSupersedeOnRegenerate() throws Exception {
        String cs = tokenOf(1, "CS");
        String qc = tokenOf(2, "QC");
        long orderId = readyOrderAt(1);

        // ---------------- 生成草稿：三列追溯全落
        MvcResult created = mvc.perform(postJson("/orders/" + orderId + "/reports", cs, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-rs-000001"}
                        """.formatted(versionOf(orderId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.templateCode").value("NORMAL"))
                .andExpect(jsonPath("$.data.traces.diagnosisRevisionId").isNumber())
                .andExpect(jsonPath("$.data.traces.quoteVersionId").isNumber())
                .andExpect(jsonPath("$.data.traces.qcCheckId").isNumber())
                .andReturn();
        long reportId = ((Number) body(created, "$.data.reportId")).longValue();
        String contentHash = body(created, "$.data.contentHash");
        assertThat(contentHash).matches("[0-9a-f]{64}");
        assertThat(jdbc.queryForObject("SELECT current_report_version_id FROM repair_order WHERE id = ?",
                Long.class, orderId)).isEqualTo(reportId);

        // 记录草稿快照
        String snapshotBefore = jdbc.queryForObject("SELECT snapshot_json FROM report_version WHERE id = ?",
                String.class, reportId);
        String hashBefore = jdbc.queryForObject("SELECT content_hash FROM report_version WHERE id = ?",
                String.class, reportId);
        Integer versionNoBefore = jdbc.queryForObject("SELECT version_no FROM report_version WHERE id = ?",
                Integer.class, reportId);
        assertThat(hashBefore).isEqualTo(contentHash);
        assertThat(snapshotBefore).contains("POWER");

        // ---------------- 签发：1 -> 2
        mvc.perform(postJson("/orders/" + orderId + "/reports/" + reportId + "/issue", qc, newIdemKey(), ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("ISSUED"))
                .andExpect(jsonPath("$.data.contentHash").value(contentHash));
        assertThat(jdbc.queryForObject("SELECT status FROM report_version WHERE id = ?", Integer.class, reportId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM report_version WHERE id = ? AND issued_by IS NOT NULL AND issued_at IS NOT NULL
                """, Integer.class, reportId)).isEqualTo(1);

        // 重复签发 -> 200 + 4102（不是 500）
        mvc.perform(postJson("/orders/" + orderId + "/reports/" + reportId + "/issue", qc, newIdemKey(), ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4102));

        // ---------------- 变更源数据：新增一版诊断（并成为当前生效版）+ 改 repair_note
        jdbc.update("""
                INSERT INTO diagnosis_revision (order_id, revision_no, fault_type, result, symptom, root_cause,
                                                suggested_action, qc_required, material_change, created_by, updated_by)
                VALUES (?, 2, 'POWER-REVISED', 1, '新现象', '新根因', '新处置', 1, 0, 'it', 'it')
                """, orderId);
        Long revisedId = jdbc.queryForObject(
                "SELECT id FROM diagnosis_revision WHERE order_id = ? AND revision_no = 2", Long.class, orderId);
        jdbc.update("UPDATE repair_order SET current_diagnosis_revision_id = ?, version = version + 1, "
                + "updated_by = 'it', updated_at = NOW(3) WHERE id = ?", revisedId, orderId);
        jdbc.update("UPDATE repair_order SET repair_note = '变更后的维修说明', version = version + 1, "
                + "updated_by = 'it', updated_at = NOW(3) WHERE id = ?", orderId);

        // 同一报告：快照字节级不变、哈希不变、版本号不变
        String snapshotAfter = jdbc.queryForObject("SELECT snapshot_json FROM report_version WHERE id = ?",
                String.class, reportId);
        assertThat(snapshotAfter).isEqualTo(snapshotBefore);
        assertThat(jdbc.queryForObject("SELECT content_hash FROM report_version WHERE id = ?", String.class, reportId))
                .isEqualTo(hashBefore);
        assertThat(jdbc.queryForObject("SELECT version_no FROM report_version WHERE id = ?", Integer.class, reportId))
                .isEqualTo(versionNoBefore);

        // GET：仍是签发时快照（不含新诊断、repairNote 是旧值）
        mvc.perform(getJson("/reports/" + reportId, cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(2))
                .andExpect(jsonPath("$.data.statusLabel").value("ISSUED"))
                .andExpect(jsonPath("$.data.contentHash").value(hashBefore))
                .andExpect(jsonPath("$.data.snapshot.diagnosis.faultType").value("POWER"))
                .andExpect(jsonPath("$.data.snapshot.diagnosis.revisionNo").value(1));

        // 正文：text/html + inline + X-Report-Status
        MvcResult html = mvc.perform(getJson("/reports/" + reportId + "/content", cs))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(html.getResponse().getContentType()).contains("text/html");
        assertThat(html.getResponse().getHeader("Content-Disposition")).contains("inline");
        assertThat(html.getResponse().getHeader("X-Report-Status")).isEqualTo("ISSUED");
        String body = html.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body).contains("维修报告");
        // 渲染只用快照：不得出现变更后的新值
        assertThat(body).doesNotContain("POWER-REVISED");

        // ---------------- 重出报告：version_no+1，supersedes 指旧版，旧版保持已签发
        MvcResult regenerated = mvc.perform(postJson("/orders/" + orderId + "/reports", cs, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-rs-000002"}
                        """.formatted(versionOf(orderId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.versionNo").value(versionNoBefore + 1))
                .andReturn();
        long secondReportId = ((Number) body(regenerated, "$.data.reportId")).longValue();
        assertThat(secondReportId).isNotEqualTo(reportId);
        assertThat(jdbc.queryForObject("SELECT supersedes_version_id FROM report_version WHERE id = ?",
                Long.class, secondReportId)).isEqualTo(reportId);
        assertThat(jdbc.queryForObject("SELECT status FROM report_version WHERE id = ?", Integer.class, reportId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT report_no FROM report_version WHERE id = ?", String.class,
                secondReportId)).isNotEqualTo(
                jdbc.queryForObject("SELECT report_no FROM report_version WHERE id = ?", String.class, reportId));

        // 两版都能分别取到，version_no 差 1
        mvc.perform(getJson("/reports/" + reportId, cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNo").value(versionNoBefore));
        mvc.perform(getJson("/reports/" + secondReportId, cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNo").value(versionNoBefore + 1))
                // 新版草稿反映变更后的数据（说明"重出"才拿到新快照）
                .andExpect(jsonPath("$.data.snapshot.diagnosis.faultType").value("POWER-REVISED"));
    }

    @Test
    @DisplayName("S50 生成报告 -> 200 + 4101；缺已确认报价 -> 200 + 4103")
    void shouldRejectGenerateWhenPreconditionMissing() throws Exception {
        String cs = tokenOf(3, "CS");
        long early = readyOrderAt(2);
        jdbc.update("UPDATE repair_order SET status = 50 WHERE id = ?", early);
        mvc.perform(postJson("/orders/" + early + "/reports", cs, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-rs-000011"}
                        """.formatted(versionOf(early))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4101));

        long noQuote = readyOrderAt(3, false);
        mvc.perform(postJson("/orders/" + noQuote + "/reports", cs, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-rs-000012"}
                        """.formatted(versionOf(noQuote))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));
    }

    @Test
    @DisplayName("客户端传只读字段（snapshotJson/contentHash）-> 400；expectedVersion 不符 -> 409/4106")
    void shouldRejectClientSuppliedReadOnlyFieldsAndStaleVersion() throws Exception {
        String cs = tokenOf(4, "CS");
        long orderId = readyOrderAt(4);

        String withSnapshot = """
                {"expectedVersion":%d,"requestId":"req-rs-000021","snapshotJson":"{}","contentHash":"deadbeef"}
                """.formatted(versionOf(orderId));
        mvc.perform(postJson("/orders/" + orderId + "/reports", cs, newIdemKey(), withSnapshot))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        String stale = """
                {"expectedVersion":%d,"requestId":"req-rs-000022"}
                """.formatted(versionOf(orderId) + 5);
        mvc.perform(postJson("/orders/" + orderId + "/reports", cs, newIdemKey(), stale))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(4106));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_version WHERE order_id = ?", Integer.class,
                orderId)).isZero();
    }

    @Test
    @DisplayName("客户读草稿 -> 404；客户读已签发 -> 200")
    void shouldHideDraftFromCustomer() throws Exception {
        String cs = tokenOf(5, "CS");
        String qc = tokenOf(6, "QC");
        long orderId = readyOrderAt(5);
        long customerId = BASE_CUSTOMER + 5;
        String customer = customerToken(customerId);

        MvcResult created = mvc.perform(postJson("/orders/" + orderId + "/reports", cs, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-rs-000031"}
                        """.formatted(versionOf(orderId))))
                .andExpect(status().isOk())
                .andReturn();
        long reportId = ((Number) body(created, "$.data.reportId")).longValue();

        // 草稿对客户 404
        mvc.perform(getJson("/reports/" + reportId, customer)).andExpect(status().isNotFound());

        // 签发后可读
        mvc.perform(postJson("/orders/" + orderId + "/reports/" + reportId + "/issue", qc, newIdemKey(), ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(getJson("/reports/" + reportId, customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    // ================================================================ 快照篡改检测（D-4）
    // 独立复核确认：verifySnapshot 有实现，但全仓无任何用例真正触发它。
    // 触发方式是**真实数据库篡改**（不是 mock）：报告草稿态（status=1）允许 UPDATE snapshot_json
    // （trg_report_version_bu 只冻结 OLD.status<>1 的行），所以这里改的是库里的字节。

    @Test
    @DisplayName("快照被篡改（改 snapshot_json 不改 hash）-> 详情/正文/签发三入口均 4102 且不出网，数据不被静默修复")
    void shouldDetectTamperedSnapshotJson() throws Exception {
        String cs = tokenOf(10, "CS");
        String qc = tokenOf(11, "QC");
        long orderId = readyOrderAt(10);

        MvcResult created = mvc.perform(postJson("/orders/" + orderId + "/reports", cs, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-rs-000101"}
                        """.formatted(versionOf(orderId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long reportId = ((Number) body(created, "$.data.reportId")).longValue();

        // ① 篡改前：正常快照必须能通过校验（否则下面的失败不说明任何问题）
        mvc.perform(getJson("/reports/" + reportId, cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.snapshot.diagnosis.faultType").value("POWER"));

        String snapshotBefore = jdbc.queryForObject(
                "SELECT snapshot_json FROM report_version WHERE id = ?", String.class, reportId);
        String hashBefore = jdbc.queryForObject(
                "SELECT content_hash FROM report_version WHERE id = ?", String.class, reportId);

        // ② 真实篡改：内容变了、hash 没变（等价于"有人直接改了库/备份还原错版本"）
        String tampered = snapshotBefore.replace("\"POWER\"", "\"POWER-TAMPERED\"");
        assertThat(tampered).as("篡改必须真的改变内容，否则本用例无效").isNotEqualTo(snapshotBefore);
        jdbc.update("UPDATE report_version SET snapshot_json = ? WHERE id = ?", tampered, reportId);

        // ③ 详情入口：4102 + 两个哈希都回给调用方（便于定位），且不得带出被篡改的 snapshot
        mvc.perform(getJson("/reports/" + reportId, cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4102))
                .andExpect(jsonPath("$.msg").value(org.hamcrest.Matchers.containsString("篡改")))
                .andExpect(jsonPath("$.data.expectedHash").value(hashBefore))
                .andExpect(jsonPath("$.data.actualHash").value(
                        com.wxxm.service.report.ReportSnapshotCanonicalizer.hashOf(tampered)))
                .andExpect(jsonPath("$.data.snapshot").doesNotExist());

        // ④ 正文入口：绝不渲染被污染的 HTML
        MvcResult content = mvc.perform(getJson("/reports/" + reportId + "/content", cs))
                .andExpect(status().isOk())
                .andReturn();
        String contentBody = content.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(contentBody).contains("4102");
        assertThat(contentBody).as("不得返回任何报告正文").doesNotContain("维修报告").doesNotContain("POWER-TAMPERED");
        assertThat(content.getResponse().getContentType()).as("错误响应不得是 HTML")
                .contains("application/json");

        // ⑤ 签发入口：篡改过的草稿不允许签发（否则等于给假内容背书）
        mvc.perform(postJson("/orders/" + orderId + "/reports/" + reportId + "/issue", qc, newIdemKey(), ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4102));
        assertThat(jdbc.queryForObject("SELECT status FROM report_version WHERE id = ?", Integer.class, reportId))
                .as("被篡改的报告必须仍是草稿").isEqualTo(1);

        // ⑥ 不得静默修复：服务只读，不能把 snapshot 写回原值、也不能顺手重算 hash
        assertThat(jdbc.queryForObject("SELECT snapshot_json FROM report_version WHERE id = ?",
                String.class, reportId)).isEqualTo(tampered);
        assertThat(jdbc.queryForObject("SELECT content_hash FROM report_version WHERE id = ?",
                String.class, reportId)).isEqualTo(hashBefore);
    }

    @Test
    @DisplayName("哈希被替换（改 content_hash 不改快照）-> 4102，actualHash 为复算值")
    void shouldDetectTamperedContentHash() throws Exception {
        String cs = tokenOf(12, "CS");
        long orderId = readyOrderAt(12);

        MvcResult created = mvc.perform(postJson("/orders/" + orderId + "/reports", cs, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-rs-000111"}
                        """.formatted(versionOf(orderId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long reportId = ((Number) body(created, "$.data.reportId")).longValue();
        String realHash = jdbc.queryForObject(
                "SELECT content_hash FROM report_version WHERE id = ?", String.class, reportId);

        // 只换 hash、内容不动：复算值仍等于原 hash，与库内假 hash 不等
        String fakeHash = "0".repeat(64);
        jdbc.update("UPDATE report_version SET content_hash = ? WHERE id = ?", fakeHash, reportId);

        mvc.perform(getJson("/reports/" + reportId, cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4102))
                .andExpect(jsonPath("$.data.expectedHash").value(fakeHash))
                .andExpect(jsonPath("$.data.actualHash").value(realHash));

        // 内容入口同样拦截
        mvc.perform(getJson("/reports/" + reportId + "/content", cs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4102));
    }

    /** 便于在断言里比较金额（避免浮点）。 */
    @SuppressWarnings("unused")
    private static BigDecimal money(String value) {
        return new BigDecimal(value);
    }
}
