package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P2 工单链路的集成测试基类（`T-P202`/`T-P203` 共用夹具）。
 *
 * <p>纪律：
 * <ul>
 *   <li>**真实登录**拿令牌再打真接口（不用 `@WithMockUser`）——要验证的是"真实认证 + 授权 + 数据范围"链路；</li>
 *   <li>夹具自建且 id 用高位（`9x00xx` / `9x0000`），**不碰种子行**；`@Transactional` 结束即回滚；</li>
 *   <li>状态机夹具（`S10`~`S80`）**直接 INSERT**：要精确构造"某状态 + 某版本"，不该驱一长串 HTTP 请求；</li>
 *   <li>金额一律 2 位小数字符串（与全项目口径一致）。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Tag("it")
@EnabledIfEnvironmentVariable(named = "DB_PASSWORD", matches = ".+", disabledReason = "未设置 DB_PASSWORD，跳过集成测试")
abstract class AbstractOrderItSupport {

    /** 隔离库守卫（P6 / 3.2）：非隔离 schema 直接失败，避免写脏共享库。 */
    @BeforeEach
    void requireIsolatedSchema() {
        IsolatedSchemaGuard.require(jdbc, getClass().getSimpleName());
    }


    /** 公开测试口令（仅测试夹具，`ADR-0047`）。 */
    protected static final String TEST_PASSWORD = "ItTestPassw0rd!2026";
    /** 种子网点（只读，`branch.id=1`）。 */
    protected static final long BRANCH_MAIN = 1L;

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected PasswordEncoder encoder;
    @Autowired
    protected com.wxxm.security.JwtService jwtService;

    /**
     * 造一个 `CUSTOMER` 主体的令牌（只带三个 `*:self` scope，不含任何 RBAC 码）。
     *
     * <p>`POST /api/mini/auth/login` 属 `T-P701` 未实现，因此测试直接用 {@code JwtService} 签发同形态令牌
     * ——这样验证的是**服务端的授权判定**，而不是登录入口。
     */
    protected String customerToken(long customerId) {
        com.wxxm.security.AuthPrincipal principal = new com.wxxm.security.AuthPrincipal(
                com.wxxm.security.AuthPrincipal.PTYPE_CUSTOMER, customerId, null, null, null,
                List.of(), Set.of("order:read:self", "order:create:self", "quote:reject:self"), null);
        return jwtService.issueAccess(principal);
    }

    // ------------------------------------------------------------------ 夹具

    /** 建网点（自定义 id，避开种子）。 */
    protected void createBranch(long id, String code) {
        jdbc.update("""
                INSERT INTO branch (id, code, name, parent_id, status, created_by, updated_by)
                VALUES (?, ?, ?, NULL, 1, 'it', 'it')
                """, id, code, "IT " + code);
    }

    /** 建账号并授予单一角色（角色码来自 `V9` 的 7 个）。 */
    protected void createUser(long id, String username, long branchId, String roleCode) {
        jdbc.update("""
                INSERT INTO sys_user (id, username, password_hash, real_name, phone, branch_id, status, deleted_at,
                                      created_by, updated_by)
                VALUES (?, ?, ?, ?, NULL, ?, 1, NULL, 'it', 'it')
                """, id, username, encoder.encode(TEST_PASSWORD), "IT " + username, branchId);
        Long roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE code = ?", Long.class, roleCode);
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES (?, ?, 'it', 'it')",
                id, roleId);
    }

    /** 真实登录拿 access token。 */
    protected String login(String username) throws Exception {
        MvcResult result = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.accessToken");
    }

    /** 客户（`uk_customer_phone` 活跃唯一：同一测试内手机号不得重复）。 */
    protected long createCustomer(long id, String name, String phone) {
        jdbc.update("""
                INSERT INTO customer (id, name, phone, type, remark, deleted_at, created_by, updated_by)
                VALUES (?, ?, ?, 1, NULL, NULL, 'it', 'it')
                """, id, name, phone);
        return id;
    }

    /** 设备（保修三输入全可空，便于构造 `W-04`~`W-06`）。 */
    protected long createDevice(long id, long customerId, String sn, LocalDate purchaseDate,
                                Integer warrantyMonths, String purchaseChannel) {
        jdbc.update("""
                INSERT INTO device (id, customer_id, brand, model, sn, purchase_date, purchase_channel,
                                    warranty_months, deleted_at, created_by, updated_by)
                VALUES (?, ?, 'ITBRAND', 'ITMODEL', ?, ?, ?, ?, NULL, 'it', 'it')
                """, id, customerId, sn, purchaseDate, purchaseChannel, warrantyMonths);
        return id;
    }

    /**
     * 直接构造某状态的工单（`S70` 会一并补齐 `ck_ro_delivered` / `ck_ro_warranty_end` 要求的列）。
     */
    protected long createOrder(long id, long customerId, long deviceId, long branchId, int status,
                               int version, Integer warrantyStatus, Integer quoteStatus) {
        LocalDateTime deliveredAt = null;
        String receiverName = null;
        String receiverPhone = null;
        BigDecimal paidAmount = null;
        LocalDate warrantyEndAt = null;
        if (status == 70) {
            deliveredAt = LocalDateTime.now();
            receiverName = "IT 签收人";
            receiverPhone = "13900000000";
            paidAmount = new BigDecimal("0.00");
            warrantyEndAt = LocalDate.now().plusMonths(12);
        }
        jdbc.update("""
                INSERT INTO repair_order (id, order_no, customer_id, device_id, branch_id, status, fault_desc,
                                          warranty_status, quote_status, nff, warranty_end_at,
                                          delivered_at, receiver_name, receiver_phone, paid_amount,
                                          version, created_by, created_at, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'IT 故障描述', ?, ?, 0, ?,
                        ?, ?, ?, ?, ?, 'it', NOW(3), 'it', NOW(3))
                """, id, orderNoOf(id), customerId, deviceId, branchId, status,
                warrantyStatus == null ? 0 : warrantyStatus,
                quoteStatus == null ? 0 : quoteStatus,
                warrantyEndAt, deliveredAt, receiverName, receiverPhone, paidAmount, version);
        return id;
    }

    /** 直接构造一条诊断版本（用于 `SUBMIT_DIAGNOSIS` / `NFF_CLOSE` 的前置）。 */
    protected long createDiagnosisRevision(long id, long orderId, int revisionNo, String faultType, int result,
                                           boolean qcRequired, String createdBy) {
        jdbc.update("""
                INSERT INTO diagnosis_revision (id, order_id, revision_no, fault_type, result, symptom, root_cause,
                                                suggested_action, parts_plan_json, qc_required, material_change,
                                                change_summary, supersedes_id, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, NULL, NULL, 'IT 建议处置', NULL, ?, 0, NULL, NULL, ?, ?)
                """, id, orderId, revisionNo, faultType, result, qcRequired ? 1 : 0, createdBy, createdBy);
        jdbc.update("""
                UPDATE repair_order SET current_diagnosis_revision_id = ?, version = version + 1, updated_by = 'it',
                                       updated_at = NOW(3) WHERE id = ?
                """, id, orderId);
        return id;
    }

    /** 绑定一张 `biz_type=1` 的诊断证据附件。 */
    protected long createEvidence(long id, long revisionId, String uploadedBy) {
        jdbc.update("""
                INSERT INTO attachment (id, biz_type, biz_id, file_name, content_type, size_bytes, sha256,
                                        storage_key, uploaded_by, created_by, updated_by)
                VALUES (?, 1, ?, 'it-evidence.jpg', 'image/jpeg', 1024, ?, ?, ?, 'it', 'it')
                """, id, revisionId, sha256Of(id), "it/storage/" + id, uploadedBy);
        return id;
    }

    /** 批准一条审批（`NFF_CLOSE` / 特批前置）。 */
    protected long createApproval(long id, int bizType, long bizId, String requestedBy, String approver,
                                  int decision, String comment) {
        jdbc.update("""
                INSERT INTO approval_record (id, biz_type, biz_id, requested_by, approver, decision, comment,
                                             approved_at, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, NOW(3), ?, ?)
                """, id, bizType, bizId, requestedBy, approver, decision, comment, approver, approver);
        return id;
    }

    // ------------------------------------------------------------------ 断言辅助

    protected int statusOf(long orderId) {
        Integer value = jdbc.queryForObject("SELECT status FROM repair_order WHERE id = ?", Integer.class, orderId);
        return value == null ? -1 : value;
    }

    protected int versionOf(long orderId) {
        Integer value = jdbc.queryForObject("SELECT version FROM repair_order WHERE id = ?", Integer.class, orderId);
        return value == null ? -1 : value;
    }

    protected long countLogs(long orderId) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM order_status_log WHERE order_id = ?", Long.class,
                orderId);
        return value == null ? 0 : value;
    }

    protected long countLogsByEventType(long orderId, int eventType) {
        Long value = jdbc.queryForObject(
                "SELECT COUNT(*) FROM order_status_log WHERE order_id = ? AND event_type = ?", Long.class,
                orderId, eventType);
        return value == null ? 0 : value;
    }

    protected LocalDateTime operatedAtOfLatestLog(long orderId) {
        return jdbc.queryForObject(
                "SELECT operated_at FROM order_status_log WHERE order_id = ? ORDER BY id DESC LIMIT 1",
                LocalDateTime.class, orderId);
    }

    // ------------------------------------------------------------------ 请求

    protected MockHttpServletRequestBuilder postJson(String path, String token, String body) {
        return post(path).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    protected MockHttpServletRequestBuilder postJson(String path, String token, String idemKey, String body) {
        return postJson(path, token, body).header("Idempotency-Key", idemKey);
    }

    protected MockHttpServletRequestBuilder patchJson(String path, String token, String body) {
        return patch(path).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    protected MockHttpServletRequestBuilder getJson(String path, String token) {
        return get(path).header("Authorization", "Bearer " + token);
    }

    /** 读响应体的 JSON 路径（空体返回 null）。 */
    protected <T> T body(MvcResult result, String path) throws Exception {
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        if (content == null || content.isBlank()) {
            return null;
        }
        return JsonPath.read(content, path);
    }

    /** 幂等键（UUID 去横线，32 位，满足 `[A-Za-z0-9_-]{8,64}`）。 */
    protected static String newIdemKey() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** 请求标识（8~32，`[A-Za-z0-9_-]`）。 */
    protected static String newRequestId() {
        return "req-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** 稳定的工单号（测试内唯一，不解析单号规则）。 */
    protected static String orderNoOf(long id) {
        return String.format("IT%014d", id);
    }

    /** 稳定 sha256（附件表 `sha256` 为 `CHAR(64)`，测试只需唯一且合规）。 */
    protected static String sha256Of(long id) {
        String hex = Long.toHexString(id);
        return "0".repeat(64 - hex.length()) + hex;
    }
}
