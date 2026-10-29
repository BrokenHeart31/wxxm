package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.JwtService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RBAC + 网点数据权限的**接口级**验收（T-P107，契约 endpoints-quote-part §8 / §9）。
 *
 * <p>纪律：
 * <ul>
 *   <li>**真实登录**拿令牌再打真接口，不使用 `@WithMockUser` —— 要验证的是"真实认证上下文 + 授权链"；</li>
 *   <li>夹具自建（`branch(2)`、`sys_user`、`part` / `part_stock` 用 id ≥ 9100），`@Transactional` 回滚，
 *       不碰种子行；</li>
 *   <li>越权必须是**真实 403 + body.code=403**，不是 200 + 空 `records`；</li>
 *   <li>金额 / 数量出网口径统一为**2 位小数字符串**（如 `"7.00"`），全项目一致。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Tag("it")
@EnabledIfEnvironmentVariable(named = "DB_PASSWORD", matches = ".+", disabledReason = "未设置 DB_PASSWORD，跳过集成测试")
class DataScopeIT {

    /** 公开测试口令（仅测试夹具，ADR-0047）。 */
    private static final String TEST_PASSWORD = "ItTestPassw0rd!2026";
    /** 本人网点（种子行 `branch.id=1`，只读）。 */
    private static final long BRANCH_MAIN = 1L;
    /** 其它网点（本类自建，回滚消失）。 */
    private static final long BRANCH_OTHER = 2L;
    /** 夹具配件 id 起点（避开种子行）。 */
    private static final long PART_A = 9101L;
    private static final long PART_B = 9104L;
    private static final long PART_DELETED = 9105L;
    private static final long PART_NO_STOCK = 9102L;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private JwtService jwtService;

    // ---------------------------------------------------------------- fixtures

    private void createBranch(long id, String code, String name) {
        jdbc.update("""
                INSERT INTO branch (id, code, name, parent_id, status, created_by, updated_by)
                VALUES (?, ?, ?, NULL, 1, 'it', 'it')
                """, id, code, name);
    }

    private void createUser(long id, String username, long branchId, String roleCode) {
        jdbc.update("""
                INSERT INTO sys_user (id, username, password_hash, real_name, phone, branch_id, status, deleted_at,
                                      created_by, updated_by)
                VALUES (?, ?, ?, ?, NULL, ?, 1, NULL, 'it', 'it')
                """, id, username, encoder.encode(TEST_PASSWORD), "IT " + username, branchId);
        Long roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE code = ?", Long.class, roleCode);
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES (?, ?, 'it', 'it')",
                id, roleId);
    }

    private void createPart(long id, String code, String name, String refPrice, int stat) {
        jdbc.update("""
                INSERT INTO part (id, code, name, unit, ref_price, status, deleted_at, created_by, updated_by)
                VALUES (?, ?, ?, '件', ?, ?, NULL, 'it', 'it')
                """, id, code, name, new java.math.BigDecimal(refPrice), stat);
    }

    private void createDeletedPart(long id, String code, String name) {
        jdbc.update("""
                INSERT INTO part (id, code, name, unit, ref_price, status, deleted_at, created_by, updated_by)
                VALUES (?, ?, ?, '件', 1.00, 1, CURRENT_TIMESTAMP(3), 'it', 'it')
                """, id, code, name);
    }

    private void createStock(long id, long partId, long branchId, String onHand, String reserved, int version) {
        jdbc.update("""
                INSERT INTO part_stock (id, part_id, branch_id, qty_on_hand, qty_reserved, version,
                                        created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, 'it', 'it')
                """, id, partId, branchId, new java.math.BigDecimal(onHand), new java.math.BigDecimal(reserved),
                version);
    }

    private String loginAccess(String username) throws Exception {
        MvcResult result = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.accessToken");
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    /** 七个角色 × 固定网点（全部建在本人网点 `branch.id=1`）。 */
    private String loginAsRole(long userId, String roleCode) throws Exception {
        String username = "it_ds_" + roleCode.toLowerCase(java.util.Locale.ROOT);
        createUser(userId, username, BRANCH_MAIN, roleCode);
        return loginAccess(username);
    }

    // ---------------------------------------------------------------- 数据范围：正例

    @Test
    @DisplayName("ADMIN / MGR 可查其它网点库存 -> 200 且 branchId=2（契约 §9 ③）")
    void shouldAllowAdminAndManagerCrossBranch() throws Exception {
        createBranch(BRANCH_OTHER, "BR2", "二网点");
        createPart(PART_A, "ITFIX-A1", "夹具配件A", "12.50", 1);
        createStock(9101L, PART_A, BRANCH_OTHER, "4.00", "1.00", 2);

        String admin = loginAsRole(9101L, "ADMIN");
        mvc.perform(get("/parts/{id}/stock", PART_A).param("branchId", String.valueOf(BRANCH_OTHER))
                        .header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.branchId").value(2))
                .andExpect(jsonPath("$.data.qtyOnHand").value("4.00"))
                .andExpect(jsonPath("$.data.available").value("3.00"));

        String mgr = loginAsRole(9102L, "MGR");
        mvc.perform(get("/parts/{id}/stock", PART_A).param("branchId", String.valueOf(BRANCH_OTHER))
                        .header("Authorization", bearer(mgr)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.branchId").value(2));
    }

    // ---------------------------------------------------------------- 数据范围：反例

    @Test
    @DisplayName("CS/TECH/QC/WH 查其它网点 -> 真实 403 + body.code=403（不是 200 + 空 records）")
    void shouldRejectCrossBranchQuery() throws Exception {
        createBranch(BRANCH_OTHER, "BR2", "二网点");
        createPart(PART_A, "ITFIX-A1", "夹具配件A", "12.50", 1);
        createStock(9101L, PART_A, BRANCH_OTHER, "4.00", "1.00", 0);

        long userId = 9110L;
        for (String role : List.of("CS", "TECH", "QC", "WH")) {
            String token = loginAsRole(userId++, role);
            mvc.perform(get("/parts/{id}/stock", PART_A).param("branchId", String.valueOf(BRANCH_OTHER))
                            .header("Authorization", bearer(token)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403));
        }
    }

    @Test
    @DisplayName("CS/TECH/QC/WH 查本人网点 -> 200 且 branchId=1")
    void shouldAllowOwnBranchQuery() throws Exception {
        createPart(PART_A, "ITFIX-A1", "夹具配件A", "12.50", 1);
        createStock(9101L, PART_A, BRANCH_MAIN, "10.00", "3.00", 1);

        long userId = 9120L;
        for (String role : List.of("CS", "TECH", "QC", "WH")) {
            String token = loginAsRole(userId++, role);
            mvc.perform(get("/parts/{id}/stock", PART_A).param("branchId", String.valueOf(BRANCH_MAIN))
                            .header("Authorization", bearer(token)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.branchId").value(1));
        }
    }

    @Test
    @DisplayName("不传 branchId：窄角色默认落本人网点 branchId=1（契约 §9 ④）")
    void shouldDefaultToOwnBranchWhenBranchIdMissing() throws Exception {
        createPart(PART_A, "ITFIX-A1", "夹具配件A", "12.50", 1);
        createStock(9101L, PART_A, BRANCH_MAIN, "10.00", "3.00", 1);

        String tech = loginAsRole(9130L, "TECH");
        mvc.perform(get("/parts/{id}/stock", PART_A).header("Authorization", bearer(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.branchId").value(1))
                .andExpect(jsonPath("$.data.qtyOnHand").value("10.00"));
    }

    @Test
    @DisplayName("CUSTOMER 主体访问员工端点 -> 403（主体类型不是 RBAC 角色）")
    void shouldRejectCustomerSubject() throws Exception {
        jdbc.update("""
                INSERT INTO customer (id, name, phone, deleted_at, created_by, updated_by)
                VALUES (9110, 'IT 数据范围客户', '13800008888', NULL, 'it', 'it')
                """);
        AuthPrincipal customer = new AuthPrincipal(AuthPrincipal.PTYPE_CUSTOMER, 9110L, null, null, null,
                List.of(), Set.of("order:read:self", "order:create:self"), null);
        String token = jwtService.issueAccess(customer);

        mvc.perform(get("/parts").header("Authorization", bearer(token)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------------------------------------------------------------- 权限层 vs 数据范围层

    @Test
    @DisplayName("FIN 未授予 part:read -> 403（权限层拦截，与网点无关）")
    void shouldRejectFinWithoutPartRead() throws Exception {
        createPart(PART_A, "ITFIX-A1", "夹具配件A", "12.50", 1);
        createStock(9101L, PART_A, BRANCH_MAIN, "10.00", "3.00", 0);

        String fin = loginAsRole(9140L, "FIN");
        mvc.perform(get("/parts").header("Authorization", bearer(fin)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/parts/{id}/stock", PART_A).header("Authorization", bearer(fin)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("停用角色（sys_role.status=0）-> 授权整体失效：/auth/me 无该权限码且 /api/parts 403（ADR-0053）")
    void shouldIgnorePermissionsOfDisabledRole() throws Exception {
        jdbc.update("""
                INSERT INTO sys_role (id, code, name, status, created_by, updated_by)
                VALUES (9200, 'IT_DS_OFF', 'IT 停用角色', 0, 'it', 'it')
                """);
        jdbc.update("""
                INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status,
                                      created_by, updated_by)
                VALUES (9200, NULL, 'IT 停用角色权限点', '/it-ds-off', 'it:ds:off', 3, 900, 1, 'it', 'it')
                """);
        jdbc.update("INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by) VALUES (9200, 9200, 'it', 'it')");
        jdbc.update("""
                INSERT INTO sys_user (id, username, password_hash, real_name, phone, branch_id, status, deleted_at,
                                      created_by, updated_by)
                VALUES (9150, 'it_ds_off', ?, 'IT 停用角色用户', NULL, 1, 1, NULL, 'it', 'it')
                """, encoder.encode(TEST_PASSWORD));
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES (9150, 9200, 'it', 'it')");

        String token = loginAccess("it_ds_off");

        // 停用角色的权限码不得进 /auth/me 的 perms（实时查库，ADR-0048）
        mvc.perform(get("/auth/me").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.perms", not(hasItem("it:ds:off"))));

        // 且因没有任何有效授权，/api/parts 必须 403（不是空列表）
        mvc.perform(get("/parts").header("Authorization", bearer(token)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("停用菜单（sys_menu.status=0）不影响授权：同一权限码的接口仍 200（ADR-0053 正例）")
    void shouldStillAuthorizeWhenMenuRowDisabled() throws Exception {
        // 只改 status 一列，@Transactional 结束即回滚（不留下种子行改动）
        Long partReadMenuId = jdbc.queryForObject("SELECT id FROM sys_menu WHERE perm_code = 'part:read'",
                Long.class);
        jdbc.update("UPDATE sys_menu SET status = 0, updated_by = 'it', updated_at = CURRENT_TIMESTAMP(3) WHERE id = ?",
                partReadMenuId);

        String cs = loginAsRole(9160L, "CS");
        mvc.perform(get("/auth/me").header("Authorization", bearer(cs)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.perms", hasItem("part:read")));
        mvc.perform(get("/parts").header("Authorization", bearer(cs)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    // ---------------------------------------------------------------- §8 参数校验

    @Test
    @DisplayName("GET /api/parts?size=101 -> 400（契约 §8 ④/⑪）")
    void shouldRejectTooLargePageSize() throws Exception {
        String token = loginAsRole(9170L, "CS");
        mvc.perform(get("/parts").param("size", "101").header("Authorization", bearer(token)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get("/parts").param("size", "100").header("Authorization", bearer(token)))
                .andExpect(status().isOk());
        mvc.perform(get("/parts").param("current", "0").header("Authorization", bearer(token)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("keyword 超过 64 字符 -> 400（契约 §8 ④）")
    void shouldRejectTooLongKeyword() throws Exception {
        String token = loginAsRole(9171L, "CS");
        mvc.perform(get("/parts").param("keyword", "k".repeat(65)).header("Authorization", bearer(token)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get("/parts").param("keyword", "k".repeat(64)).header("Authorization", bearer(token)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("无令牌访问 /api/parts -> 真实 401")
    void shouldRejectAnonymousAccess() throws Exception {
        mvc.perform(get("/parts"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    // ---------------------------------------------------------------- §8 查询语义

    @Test
    @DisplayName("只返回未删除配件，且 status 过滤生效（契约 §8 ⑤ / ⑬ shouldListActivePartsOnly）")
    void shouldListActivePartsOnly() throws Exception {
        createPart(PART_A, "ITFIX-A1", "夹具配件A", "12.50", 1);
        createPart(PART_B, "ITFIX-A2", "夹具配件B", "3.00", 0);
        createDeletedPart(PART_DELETED, "ITFIX-A3", "夹具配件C-已删");

        String token = loginAsRole(9180L, "CS");

        mvc.perform(get("/parts").param("keyword", "ITFIX").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.current").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.pages").value(1))
                .andExpect(jsonPath("$.data.records[*].partId", hasItem((int) PART_A)))
                .andExpect(jsonPath("$.data.records[*].partId", hasItem((int) PART_B)))
                .andExpect(jsonPath("$.data.records[*].partId", not(hasItem((int) PART_DELETED))));

        mvc.perform(get("/parts").param("keyword", "ITFIX").param("status", "1")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].partId").value((int) PART_A))
                .andExpect(jsonPath("$.data.records[0].code").value("ITFIX-A1"))
                .andExpect(jsonPath("$.data.records[0].name").value("夹具配件A"))
                .andExpect(jsonPath("$.data.records[0].unit").value("件"))
                .andExpect(jsonPath("$.data.records[0].refPrice").value("12.50"))
                .andExpect(jsonPath("$.data.records[0].status").value(1));
    }

    @Test
    @DisplayName("keyword 同时模糊匹配 code 与 name（契约 §8 ⑤ / ⑬ shouldFilterPartsByKeyword）")
    void shouldFilterPartsByKeyword() throws Exception {
        createPart(PART_A, "ITFIX-A1", "夹具配件甲", "12.50", 1);
        createPart(PART_B, "ITFIX-A2", "夹具配件乙", "3.00", 1);

        String token = loginAsRole(9181L, "CS");

        // 按 code 命中
        mvc.perform(get("/parts").param("keyword", "ITFIX-A2").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].partId").value((int) PART_B));
        // 按 name 命中
        mvc.perform(get("/parts").param("keyword", "配件甲").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].partId").value((int) PART_A));
        // 无命中：total=0 -> pages=0（契约口径）
        mvc.perform(get("/parts").param("keyword", "ITFIX-NOTHING").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.pages").value(0))
                .andExpect(jsonPath("$.data.records").isEmpty());
    }

    // ---------------------------------------------------------------- §9 库存语义

    @Test
    @DisplayName("无 part_stock 行 -> 全 0 且 stockInitialized=false，不造行（契约 §9 ⑤ / ⑬ shouldReturnZeroStockWhenNoRow）")
    void shouldReturnZeroStockWhenNoRow() throws Exception {
        createPart(PART_NO_STOCK, "ITFIX-NOSTK", "夹具配件-无库存行", "1.00", 1);
        String tech = loginAsRole(9190L, "TECH");

        mvc.perform(get("/parts/{id}/stock", PART_NO_STOCK).header("Authorization", bearer(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.partId").value((int) PART_NO_STOCK))
                .andExpect(jsonPath("$.data.branchId").value(1))
                .andExpect(jsonPath("$.data.qtyOnHand").value("0.00"))
                .andExpect(jsonPath("$.data.qtyReserved").value("0.00"))
                .andExpect(jsonPath("$.data.available").value("0.00"))
                .andExpect(jsonPath("$.data.version").value(0))
                .andExpect(jsonPath("$.data.stockInitialized").value(false));

        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM part_stock WHERE part_id = ?", Integer.class,
                PART_NO_STOCK);
        assertThat(rows).isZero();
    }

    @Test
    @DisplayName("available = qty_on_hand - qty_reserved（10 - 3 = 7.00，服务端算，契约 §9 ⑩ / ⑬）")
    void shouldReturnAvailableAsDifference() throws Exception {
        createPart(PART_A, "ITFIX-A1", "夹具配件A", "12.50", 1);
        createStock(9101L, PART_A, BRANCH_MAIN, "10.00", "3.00", 4);
        String tech = loginAsRole(9191L, "TECH");

        mvc.perform(get("/parts/{id}/stock", PART_A).header("Authorization", bearer(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.qtyOnHand").value("10.00"))
                .andExpect(jsonPath("$.data.qtyReserved").value("3.00"))
                .andExpect(jsonPath("$.data.available").value("7.00"))
                .andExpect(jsonPath("$.data.version").value(4))
                .andExpect(jsonPath("$.data.stockInitialized").value(true));
    }

    @Test
    @DisplayName("配件不存在或已软删 -> 404（契约 §9 ⑤）")
    void shouldReturnNotFoundForMissingPart() throws Exception {
        createDeletedPart(PART_DELETED, "ITFIX-A3", "夹具配件C-已删");
        String tech = loginAsRole(9192L, "TECH");

        mvc.perform(get("/parts/{id}/stock", 999_999L).header("Authorization", bearer(tech)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
        mvc.perform(get("/parts/{id}/stock", PART_DELETED).header("Authorization", bearer(tech)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }
}
