package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 权限版本与强制重新认证（`T-P615` / `ADR-0081`）。
 *
 * <p>验证的是**安全事实**，不是"页面显示"：
 * <ol>
 *   <li>改角色授权后，持有该角色的旧令牌**不能**继续用旧权限；</li>
 *   <li>改某个人的角色/网点后，只有这个人的旧令牌失效；</li>
 *   <li>管理员不能改自己持有的角色（防自我提权）；</li>
 *   <li>高危系统权限不能授予非 ADMIN 角色；</li>
 *   <li>并发编辑用 `expectedVersion` 拦住。</li>
 * </ol>
 *
 * <p>本类会临时改 `TECH` 的权限集，`@AfterEach` 必须还原（否则后续用例的权限矩阵会漂）。
 */
@Tag("it")
@DisplayName("T-P615 权限版本与强制重新认证")
class AdminPermissionVersionIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_482_000L;

    private List<String> techPermsBackup;

    @BeforeEach
    void snapshotTechPerms() {
        IsolatedSchemaGuard.require(jdbc, getClass().getSimpleName());
        techPermsBackup = jdbc.queryForList("""
                SELECT m.perm_code
                  FROM sys_role r
                  JOIN sys_role_menu rm ON rm.role_id = r.id
                  JOIN sys_menu m ON m.id = rm.menu_id
                 WHERE r.code = 'TECH' AND m.perm_code IS NOT NULL
                 ORDER BY m.perm_code
                """, String.class);
        assertThat(techPermsBackup).isNotEmpty();
    }

    @AfterEach
    void restoreTechPerms() {
        if (techPermsBackup == null) {
            return;
        }
        jdbc.update("""
                DELETE FROM sys_role_menu
                 WHERE role_id = (SELECT id FROM sys_role WHERE code = 'TECH')
                   AND menu_id IN (SELECT id FROM sys_menu WHERE perm_code IS NOT NULL)
                """);
        for (String perm : techPermsBackup) {
            jdbc.update("""
                    INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by)
                    SELECT r.id, m.id, 'it-restore', 'it-restore'
                      FROM sys_role r, sys_menu m
                     WHERE r.code = 'TECH' AND m.perm_code = ?
                    """, perm);
        }
        // 还原也是一次授权变化：代次 +1，避免下一个用例拿到"旧令牌仍有效"的假绿。
        jdbc.update("UPDATE sys_role SET auth_version = auth_version + 1 WHERE code = 'TECH'");
    }

    @Test
    @DisplayName("改角色授权：旧令牌 401 + 明确原因；重新登录拿到新权限")
    void shouldInvalidateTokensOfRoleMembers() throws Exception {
        String admin = adminToken(1);
        String tech = techToken(2);

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + tech))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.perms[?(@ == 'qc:inspect')]").isEmpty());

        List<String> target = techPermsBackup.stream()
                .filter((perm) -> !"order:read".equals(perm))
                .toList();
        int version = previewVersion(admin, "TECH", target);
        mvc.perform(put("/admin/roles/TECH/permissions")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(target, version, "IT 收回 TECH 的 order:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(version + 1));

        // 旧令牌：401 + 明确原因（前端据此跳过续期、要求重新登录）
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + tech))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Auth-Reason", "AUTH_VERSION_CHANGED"));

        // 审计：改授权必须留痕（动作码 + 前后差异 + 原因）
        mvc.perform(get("/admin/audit-logs?action=sys.role.permissions&current=1&size=5")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].action").value("sys.role.permissions"))
                .andExpect(jsonPath("$.data.records[0].targetId").value("TECH"))
                .andExpect(jsonPath("$.data.records[0].detail.reason").value("IT 收回 TECH 的 order:read"));

        // 重新登录：拿到新权限集（不带 order:read）
        String fresh = login("it_pv_tech_2");
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + fresh))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.perms[?(@ == 'order:read')]").isEmpty());
    }

    @Test
    @DisplayName("不能修改自己持有的角色（防自我提权）")
    void shouldRejectEditingOwnRole() throws Exception {
        String admin = adminToken(3);
        mvc.perform(post("/admin/roles/ADMIN/permissions/preview")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("换岗位：只有被调整的人旧令牌失效，其他同事不受影响")
    void shouldInvalidateOnlyTargetUserWhenRolesChange() throws Exception {
        String admin = adminToken(4);
        long csId = BASE_USER + 5;
        createUser(csId, "it_pv_cs_5", BRANCH_MAIN, "CS");
        long qcId = BASE_USER + 6;
        createUser(qcId, "it_pv_qc_6", BRANCH_MAIN, "QC");
        String csToken = login("it_pv_cs_5");
        String qcToken = login("it_pv_qc_6");

        mvc.perform(put("/admin/users/" + csId + "/roles")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleCodes\":[\"QC\"],\"expectedVersion\":" + rowVersion(csId) + "}"))
                .andExpect(status().isOk());

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + csToken))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Auth-Reason", "AUTH_VERSION_CHANGED"));
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + qcToken))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("调网点：旧令牌失效（网点是数据范围维度，不能沿用旧值）")
    void shouldInvalidateTokenWhenBranchChanges() throws Exception {
        String admin = adminToken(7);
        String code = "ITMV" + System.nanoTime() % 100000;
        MvcResult created = mvc.perform(post("/admin/branches")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"IT 调动网点\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Number branchId = JsonPath.read(created.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.id");

        long userId = BASE_USER + 8;
        createUser(userId, "it_pv_move_8", BRANCH_MAIN, "TECH");
        String token = login("it_pv_move_8");

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/admin/users/" + userId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"realName\":\"IT move\",\"branchId\":" + branchId
                                + ",\"expectedVersion\":" + rowVersion(userId) + "}"))
                .andExpect(status().isOk());

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Auth-Reason", "AUTH_VERSION_CHANGED"));
    }

    @Test
    @DisplayName("高危系统权限不能授予非 ADMIN 角色")
    void shouldRejectSysPermissionForNonAdminRole() throws Exception {
        String admin = adminToken(9);
        List<String> target = new java.util.ArrayList<>(techPermsBackup);
        target.add("sys:user:write");
        mvc.perform(post("/admin/roles/TECH/permissions/preview")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(target, 0, "IT 尝试越权授予")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("并发编辑：expectedVersion 不符返回 409")
    void shouldRejectStaleExpectedVersion() throws Exception {
        String admin = adminToken(10);
        int current = previewVersion(admin, "TECH", techPermsBackup);
        mvc.perform(put("/admin/roles/TECH/permissions")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(techPermsBackup, current + 1, "IT 用过期的版本提交")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.currentVersion").isNumber());
    }

    @Test
    @DisplayName("员工资料/角色并发：过期版本 409，且不覆盖他人修改")
    void shouldRejectStaleUserRowVersion() throws Exception {
        String admin = adminToken(12);
        long userId = BASE_USER + 13;
        createUser(userId, "it_pv_ver_13", BRANCH_MAIN, "TECH");
        long v0 = rowVersion(userId);

        // ① 正常提交：版本 +1
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/admin/users/" + userId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"realName\":\"IT ver A\",\"branchId\":" + BRANCH_MAIN
                                + ",\"expectedVersion\":" + v0 + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(v0 + 1))
                .andExpect(jsonPath("$.data.realName").value("IT ver A"));

        // ② 用同一个旧版本再提交：409 + currentVersion，而不是静默覆盖
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/admin/users/" + userId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"realName\":\"IT ver B\",\"branchId\":" + BRANCH_MAIN
                                + ",\"expectedVersion\":" + v0 + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.currentVersion").value(v0 + 1));

        // ③ 资料仍是 ① 写的那份
        assertThat(jdbc.queryForObject("SELECT real_name FROM sys_user WHERE id = ?", String.class, userId))
                .isEqualTo("IT ver A");

        // ④ 不带版本 → 400；带过期版本改角色 → 409
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/admin/users/" + userId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"realName\":\"IT ver C\",\"branchId\":" + BRANCH_MAIN + "}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/admin/users/" + userId + "/roles")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleCodes\":[\"QC\"],\"expectedVersion\":" + v0 + "}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("强制下线：不停用账号，但旧令牌立即失效")
    void shouldRevokeSessionsWithoutDisabling() throws Exception {
        String admin = adminToken(11);
        long userId = BASE_USER + 12;
        createUser(userId, "it_pv_revoke_12", BRANCH_MAIN, "TECH");
        MvcResult firstLogin = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_pv_revoke_12\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        String body = firstLogin.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String token = JsonPath.read(body, "$.data.accessToken");
        String refresh = JsonPath.read(body, "$.data.refreshToken");
        String other = login("it_pv_revoke_12");

        mvc.perform(post("/admin/users/" + userId + "/revoke-sessions")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Auth-Reason", "AUTH_VERSION_CHANGED"));

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + other))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refresh + "\"}"))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_auth_session WHERE user_id=? AND revoked_at IS NOT NULL",
                Integer.class, userId)).isEqualTo(2);

        // 账号仍是启用状态：重新登录即可继续工作
        String fresh = login("it_pv_revoke_12");
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + fresh))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("多角色账号：低代次角色授权变化不被较高代次遮盖")
    void shouldInvalidateWhenNonMaximumRoleChanges() throws Exception {
        long userId = BASE_USER + 25;
        createUser(userId, "it_pv_multi_25", BRANCH_MAIN, "TECH");
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) "
                + "SELECT ?, id, 'it', 'it' FROM sys_role WHERE code='QC'", userId);
        jdbc.update("UPDATE sys_role SET auth_version=100 WHERE code='TECH'");
        jdbc.update("UPDATE sys_role SET auth_version=1 WHERE code='QC'");
        String token = login("it_pv_multi_25");
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        jdbc.update("UPDATE sys_role SET auth_version=auth_version+1 WHERE code='QC'");
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Auth-Reason", "AUTH_VERSION_CHANGED"));
    }

    // ------------------------------------------------------------------ 辅助

    /**
     * 读取账号当前 `row_version`（`V18`）。
     *
     * <p>资料/角色更新必须带 `expectedVersion`（`P1-3`）：没带 → 400，带错 → 409。
     * 测试夹具每次改动前都重新读一次，避免用例之间相互影响。
     */
    private long rowVersion(long userId) {
        Long version = jdbc.queryForObject("SELECT row_version FROM sys_user WHERE id = ?", Long.class, userId);
        return version == null ? 0L : version;
    }

    private String adminToken(long seq) throws Exception {
        long id = BASE_USER + seq;
        createUser(id, username("admin", seq), BRANCH_MAIN, "ADMIN");
        return login(username("admin", seq));
    }

    private String techToken(long seq) throws Exception {
        long id = BASE_USER + seq;
        createUser(id, username("tech", seq), BRANCH_MAIN, "TECH");
        return login(username("tech", seq));
    }

    private static String username(String role, long seq) {
        return "it_pv_" + role.toLowerCase(Locale.ROOT) + "_" + seq;
    }

    private int previewVersion(String admin, String roleCode, List<String> perms) throws Exception {
        MvcResult result = mvc.perform(post("/admin/roles/" + roleCode + "/permissions/preview")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(perms, 0, "IT 预览")))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.currentVersion");
    }

    private static String body(List<String> perms, int version, String reason) {
        StringBuilder sb = new StringBuilder("{\"permCodes\":[");
        for (int i = 0; i < perms.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(perms.get(i)).append('"');
        }
        sb.append("],\"expectedVersion\":").append(version)
                .append(",\"reason\":\"").append(reason).append("\"}");
        return sb.toString();
    }
}
