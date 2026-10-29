package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P2 核心闭环的端到端验收（`T-P215` 链路；契约 `endpoints-order.md` §1/§10/§12、
 * `endpoints-quote-part.md §1`~`§4`、`endpoints-qc-report.md §1`~`§3`）。
 *
 * <p>**一条真 HTTP 全链路**（除签名附件这一张夹具，全部走真端点）：
 * 建单 → `START_DIAGNOSIS` → 诊断 → 保修裁决（在保）→ 报价 → 发送 → `CONFIRM_QUOTE` →
 * `COMPLETE_REPAIR` → 质检不合格 → `QC_RETURN` → 再修 → 第二轮质检通过 → `PASS_QC` →
 * 生成报告 → 签发 → `DELIVER` → `S70`。
 *
 * <p>逐段断言 `status`、`order_status_log` 行数与 `event_type`、`version` 严格递增，
 * 最后断言 `S70` 终态且时间线完整（10 行：7 正向 + 1 退回 + 2 字段变更）。
 */
class P2EndToEndIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_471_000L;
    private static final long BASE_SIGN = 9_471_500L;

    private String tokenOf(long seq, String role) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_e2e_" + role.toLowerCase(Locale.ROOT) + "_" + seq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    private static String actionBody(String action, int expectedVersion, String payload, String requestId) {
        return """
                {"action":"%s","expectedVersion":%d,"payload":%s,"requestId":"%s"}
                """.formatted(action, expectedVersion, payload, requestId);
    }

    @Test
    @DisplayName("全链路：建单 -> 诊断 -> 在保 -> 报价确认 -> 维修 -> 质检不合格退回再修 -> 通过 -> 报告签发 -> 交付 S70")
    void shouldRunFullCoreLoopOverHttp() throws Exception {
        String mgr = tokenOf(1, "MGR");
        String phone = String.format("1397%07d", 1L);

        // ---------------- 1) 建单：S10 / version=0
        MvcResult created = mvc.perform(postJson("/orders", mgr, newIdemKey(), """
                        {"customer":{"name":"IT 端到端客户","phone":"%s","type":1},
                         "device":{"brand":"E2EBRAND","model":"E2EMODEL","sn":"SN-IT-E2E-1",
                                   "purchaseDate":"%s","purchaseChannel":"JD","warrantyMonths":12},
                         "faultDesc":"无法开机","requestId":"req-e2e-000001"}
                        """.formatted(phone, LocalDate.now().minusMonths(3))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(10))
                .andReturn();
        long orderId = ((Number) body(created, "$.data.orderId")).longValue();
        assertThat(statusOf(orderId)).isEqualTo(10);
        assertThat(versionOf(orderId)).isZero();
        assertThat(countLogs(orderId)).isEqualTo(1); // ORDER_CREATE

        int version = 0;

        // ---------------- 2) START_DIAGNOSIS：10 -> 20
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("START_DIAGNOSIS", version, "{}", "req-e2e-000002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(20));
        assertThat(versionOf(orderId)).isEqualTo(++version);
        assertThat(countLogsByEventType(orderId, 1)).isEqualTo(2);

        // ---------------- 3) 诊断（REPAIRABLE，需要质检）
        MvcResult diagnosis = mvc.perform(postJson("/orders/" + orderId + "/diagnoses", mgr, newIdemKey(), """
                        {"faultType":"POWER","result":"REPAIRABLE","symptom":"按下电源无反应",
                         "rootCause":"充电排线断裂","suggestedAction":"更换充电排线",
                         "qcRequired":true,"requestId":"req-e2e-000003"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long revisionId = ((Number) body(diagnosis, "$.data.revisionId")).longValue();
        version = versionOf(orderId); // 提交诊断会回写指针并 +1（不写流水）

        // ---------------- 4) 保修裁决：在保（S20）
        mvc.perform(postJson("/orders/" + orderId + "/warranty-decisions", mgr, newIdemKey(), """
                        {"decision":"IN_WARRANTY","reason":"购机日期在保修期内且渠道正规，判定在保",
                         "expectedVersion":%d,"requestId":"req-e2e-000004"}
                        """.formatted(version)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.warrantyStatus").value(1));
        version = versionOf(orderId);
        assertThat(countLogsByEventType(orderId, 6)).isEqualTo(1); // 裁决写 1 行字段变更

        // ---------------- 5) SUBMIT_DIAGNOSIS：20 -> 30
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("SUBMIT_DIAGNOSIS", version,
                                "{\"diagnosisRevisionId\":" + revisionId + "}", "req-e2e-000005")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusCode").value(30));
        version = versionOf(orderId);

        // ---------------- 6) 报价草稿 + 发送
        MvcResult quote = mvc.perform(postJson("/orders/" + orderId + "/quotes", mgr, newIdemKey(), """
                        {"items":[{"itemType":1,"name":"更换充电排线工时","unit":"小时",
                                   "unitPrice":"100.00","qty":"1.00"}],
                         "taxRate":0.13,"expectedVersion":%d,"requestId":"req-e2e-000006"}
                        """.formatted(version)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.amountGross").value("113.00"))
                .andReturn();
        long quoteId = ((Number) body(quote, "$.data.versionId")).longValue();
        String snapshotHash = body(quote, "$.data.snapshotHash");
        version = versionOf(orderId);

        mvc.perform(postJson("/orders/" + orderId + "/quotes/" + quoteId + "/send", mgr, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-e2e-000007"}
                        """.formatted(version)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("SENT"));
        version = versionOf(orderId);
        assertThat(countLogsByEventType(orderId, 6)).isEqualTo(2); // QUOTE_SEND 再写 1 行

        // ---------------- 7) CONFIRM_QUOTE：30 -> 40
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("CONFIRM_QUOTE", version,
                                "{\"quoteVersionId\":" + quoteId + ",\"snapshotHash\":\"" + snapshotHash + "\"}",
                                "req-e2e-000008")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(40));
        version = versionOf(orderId);

        // ---------------- 8) COMPLETE_REPAIR：40 -> 50
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("COMPLETE_REPAIR", version,
                                "{\"repairNote\":\"更换充电排线\"}", "req-e2e-000009")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusCode").value(50));
        version = versionOf(orderId);

        // ---------------- 9) 第一轮质检：FUNCTION 不合格
        MvcResult qc1 = mvc.perform(postJson("/orders/" + orderId + "/qc", mgr, newIdemKey(), """
                        {"items":[
                           {"checkCode":"APPEARANCE","checkName":"外观","conclusion":"PASS"},
                           {"checkCode":"FUNCTION","checkName":"功能","conclusion":"FAIL","remark":"仍无法开机"},
                           {"checkCode":"BATTERY","checkName":"电池","conclusion":"PASS"},
                           {"checkCode":"SCREEN","checkName":"屏幕","conclusion":"PASS"}],
                         "requestId":"req-e2e-000010"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.roundNo").value(1))
                .andExpect(jsonPath("$.data.result").value(2))
                .andReturn();
        long qc1Id = ((Number) body(qc1, "$.data.qcCheckId")).longValue();

        // ---------------- 10) QC_RETURN：50 -> 40（event_type=2）
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("QC_RETURN", version,
                                "{\"qcCheckId\":" + qc1Id + ",\"reason\":\"功能项不合格，退回重修\"}",
                                "req-e2e-000011")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusCode").value(40));
        version = versionOf(orderId);
        assertThat(countLogsByEventType(orderId, 2)).isEqualTo(1);

        // ---------------- 11) 再修：40 -> 50
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("COMPLETE_REPAIR", version,
                                "{\"repairNote\":\"重新焊接电源座\"}", "req-e2e-000012")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusCode").value(50));
        version = versionOf(orderId);

        // ---------------- 12) 第二轮质检：全 PASS
        MvcResult qc2 = mvc.perform(postJson("/orders/" + orderId + "/qc", mgr, newIdemKey(), """
                        {"items":[
                           {"checkCode":"APPEARANCE","checkName":"外观","conclusion":"PASS"},
                           {"checkCode":"FUNCTION","checkName":"功能","conclusion":"PASS"},
                           {"checkCode":"BATTERY","checkName":"电池","conclusion":"PASS"},
                           {"checkCode":"SCREEN","checkName":"屏幕","conclusion":"PASS"}],
                         "requestId":"req-e2e-000013"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.roundNo").value(2))
                .andExpect(jsonPath("$.data.result").value(1))
                .andReturn();
        long qc2Id = ((Number) body(qc2, "$.data.qcCheckId")).longValue();

        // ---------------- 13) PASS_QC：50 -> 60
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(),
                        actionBody("PASS_QC", version, "{\"qcCheckId\":" + qc2Id + "}", "req-e2e-000014")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusCode").value(60));
        version = versionOf(orderId);

        // ---------------- 14) 生成报告草稿
        MvcResult report = mvc.perform(postJson("/orders/" + orderId + "/reports", mgr, newIdemKey(), """
                        {"expectedVersion":%d,"requestId":"req-e2e-000015"}
                        """.formatted(version)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.versionNo").value(1))
                .andExpect(jsonPath("$.data.traces.qcCheckId").value(qc2Id))
                .andReturn();
        long reportId = ((Number) body(report, "$.data.reportId")).longValue();
        version = versionOf(orderId);

        // ---------------- 15) 签发报告
        mvc.perform(postJson("/orders/" + orderId + "/reports/" + reportId + "/issue", mgr, newIdemKey(), ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("ISSUED"));
        assertThat(jdbc.queryForObject("SELECT status FROM report_version WHERE id = ?", Integer.class, reportId))
                .isEqualTo(2);

        // ---------------- 16) 交付签名附件（唯一夹具：附件上传端点未实现）
        long signId = BASE_SIGN + 1;
        jdbc.update("""
                INSERT INTO attachment (id, biz_type, biz_id, file_name, content_type, size_bytes, sha256,
                                        storage_key, uploaded_by, created_by, updated_by)
                VALUES (?, 3, ?, 'it-e2e-sign.jpg', 'image/jpeg', 2048, ?, ?, 'it_e2e_mgr_1', 'it', 'it')
                """, signId, orderId, sha256Of(signId), "it/sign/" + signId);

        // ---------------- 17) DELIVER：60 -> 70
        mvc.perform(postJson("/orders/" + orderId + "/actions", mgr, newIdemKey(), """
                        {"action":"DELIVER","expectedVersion":%d,"payload":{
                           "receiverName":"IT 端到端签收","receiverPhone":"13900009999",
                           "signatureAttachmentId":%d,"paidAmount":"0.00"},
                         "requestId":"req-e2e-000016"}
                        """.formatted(version, signId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(70));

        // ---------------- 终态断言：S70 + 时间线完整
        assertThat(statusOf(orderId)).isEqualTo(70);
        assertThat(versionOf(orderId)).isGreaterThan(version);

        // 11 行流水：8 正向（建单/开工/提交诊断/确认报价/两次完工/过检/交付）+ 1 退回 + 2 字段变更
        assertThat(countLogs(orderId)).isEqualTo(11);
        assertThat(countLogsByEventType(orderId, 1)).isEqualTo(8);
        assertThat(countLogsByEventType(orderId, 2)).isEqualTo(1);
        assertThat(countLogsByEventType(orderId, 6)).isEqualTo(2);
        assertThat(countLogsByEventType(orderId, 3)).isZero();
        assertThat(countLogsByEventType(orderId, 4)).isZero();

        // 时间线顺序与终态一致（DESC 取最后一条必须是 DELIVER -> 70）
        String lastAction = jdbc.queryForObject(
                "SELECT action FROM order_status_log WHERE order_id = ? ORDER BY id DESC LIMIT 1",
                String.class, orderId);
        assertThat(lastAction).isEqualTo("DELIVER");

        // 两轮质检都在，且第一轮结论未被改写
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qc_check WHERE order_id = ?", Integer.class, orderId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, qc1Id))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT result FROM qc_check WHERE id = ?", Integer.class, qc2Id))
                .isEqualTo(1);

        // 质保期 = 交付日 + 3 月
        LocalDateTime deliveredAt = jdbc.queryForObject(
                "SELECT delivered_at FROM repair_order WHERE id = ?", LocalDateTime.class, orderId);
        LocalDate warrantyEndAt = jdbc.queryForObject(
                "SELECT warranty_end_at FROM repair_order WHERE id = ?", LocalDate.class, orderId);
        assertThat(warrantyEndAt).isEqualTo(deliveredAt.toLocalDate().plusMonths(3));

        // 已签发报告仍可取到，且正文可渲染
        mvc.perform(getJson("/reports/" + reportId, mgr))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statusLabel").value("ISSUED"));
        MvcResult html = mvc.perform(getJson("/reports/" + reportId + "/content", mgr))
                .andExpect(status().isOk())
                .andReturn();
        String body = html.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("维修报告").contains("质保到期日");
    }
}
