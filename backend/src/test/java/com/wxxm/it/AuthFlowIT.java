package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.JwtService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 认证与授权链路集成测试（层 2：登录 -> 令牌 -> 方法级鉴权 -> 真实 401/403）。
 *
 * <p>数据库口径：本地 wxxm_test（ADR-0049 选项 A，串行独占）。
 * 夹具全部是**自建行 + @Transactional 回滚**，不修改任何种子行（T-P111 的 D-16 教训）。
 * 口令为**公开测试口令**（测试夹具专用，与开发/演示口令严格分层，ADR-0047）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Tag("it")
@EnabledIfEnvironmentVariable(named = "DB_PASSWORD", matches = ".+", disabledReason = "未设置 DB_PASSWORD，跳过集成测试")
class AuthFlowIT {

    /** 公开测试口令（只用于测试夹具自建账号，禁止用于任何真实环境）。 */
    private static final String TEST_PASSWORD = "ItTestPassw0rd!2026";
    /** 与 application-test.yml 一致的测试密钥（公开值，仅测试）。 */
    private static final String TEST_SECRET = "wxxm-integration-test-secret-key-0123456789abcdef";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private JwtService jwtService;

    @BeforeEach
    void requireIsolatedSchema() {
        IsolatedSchemaGuard.require(jdbc, getClass().getSimpleName());
    }
    // ---------------------------------------------------------------- fixtures

    private void createUser(long id, String username, String passwordHash, String roleCode, int status) {
        jdbc.update("""
                INSERT INTO sys_user (id, username, password_hash, real_name, phone, branch_id, status, deleted_at,
                                      created_by, updated_by)
                VALUES (?, ?, ?, ?, NULL, 1, ?, NULL, 'it', 'it')
                """, id, username, passwordHash, "IT " + username, status);
        Long roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE code = ?", Long.class, roleCode);
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES (?, ?, 'it', 'it')",
                id, roleId);
    }

    private void createBcryptUser(long id, String username, String roleCode) {
        createUser(id, username, encoder.encode(TEST_PASSWORD), roleCode, 1);
    }

    private Long roleId(String code) {
        return jdbc.queryForObject("SELECT id FROM sys_role WHERE code = ?", Long.class, code);
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.accessToken");
    }

    // ---------------------------------------------------------------- tests

    @Test
    @DisplayName("合法账号登录：返回双 token + perms，且 /auth/me 含 diagnosis:write（TECH，层 2）")
    void shouldLoginAndExposeTechPerms() throws Exception {
        createBcryptUser(9001L, "it_tech", "TECH");
        String access = login("it_tech", TEST_PASSWORD);

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.ptype").value("STAFF"))
                .andExpect(jsonPath("$.data.username").value("it_tech"))
                .andExpect(jsonPath("$.data.perms", hasItem("diagnosis:write")))
                .andExpect(jsonPath("$.data.roles[0].code").value("TECH"));

        // 层 2：方法级 @PreAuthorize + 真实登录链 -> 200
        mvc.perform(get("/probe/diagnosis-write").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.probe").value("diagnosis:write"));
    }

    @Test
    @DisplayName("错误口令 -> 真实 HTTP 401（且不泄露用户是否存在）")
    void shouldRejectWrongPassword() throws Exception {
        createBcryptUser(9002L, "it_cs", "CS");
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_cs\",\"password\":\"WrongPassw0rd!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"no_such_user\",\"password\":\"WrongPassw0rd!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.msg").value("用户名或密码错误"));
    }

    @Test
    @DisplayName("防后门反例：password_hash='CHANGE_ME' 的账号用 CHANGE_ME 登录必须 401（不得跳过校验）")
    void shouldRejectPlaceholderPassword() throws Exception {
        createUser(9003L, "it_placeholder", "CHANGE_ME", "TECH", 1);

        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_placeholder\",\"password\":\"CHANGE_ME\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 用任意正常口令也不得成功
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_placeholder\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("停用账号 -> 401")
    void shouldRejectDisabledUser() throws Exception {
        createUser(9004L, "it_disabled", encoder.encode(TEST_PASSWORD), "TECH", 0);
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_disabled\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("无令牌访问 /auth/me -> 真实 HTTP 401 且为 JSON")
    void shouldRejectMeWithoutToken() throws Exception {
        mvc.perform(get("/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @DisplayName("过期 access token -> 401")
    void shouldRejectExpiredAccessToken() throws Exception {
        SecretKey key = Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8));
        String expired = Jwts.builder()
                .subject("9001").id(UUID.randomUUID().toString())
                .claim("ptype", "STAFF").claim("roles", List.of("TECH"))
                .claim("perms", List.of("diagnosis:write")).claim("branchId", 1).claim("typ", "access")
                .issuedAt(new Date(System.currentTimeMillis() - 120_000L))
                .expiration(new Date(System.currentTimeMillis() - 60_000L))
                .signWith(key, Jwts.SIG.HS256).compact();

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("/auth/me 的 perms 实时查库：删掉授权后立即消失")
    void shouldReloadPermsRealtime() throws Exception {
        createBcryptUser(9005L, "it_tech2", "TECH");
        String access = login("it_tech2", TEST_PASSWORD);

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(jsonPath("$.data.perms", hasItem("diagnosis:write")));

        Long menuId = jdbc.queryForObject("SELECT id FROM sys_menu WHERE perm_code = 'diagnosis:write'", Long.class);
        jdbc.update("DELETE FROM sys_role_menu WHERE role_id = ? AND menu_id = ?", roleId("TECH"), menuId);

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.perms", not(hasItem("diagnosis:write"))));
    }

    @Test
    @DisplayName("FIN 不具备 quote:confirm：/me 反例 + 调需 diagnosis:write 的探针得真实 403")
    void shouldNotGrantStaffPermsToFin() throws Exception {
        createBcryptUser(9006L, "it_fin", "FIN");
        String access = login("it_fin", TEST_PASSWORD);

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roles[0].code").value("FIN"))
                .andExpect(jsonPath("$.data.perms", not(hasItem("quote:confirm"))))
                .andExpect(jsonPath("$.data.perms", hasItem("finance:refund")));

        mvc.perform(get("/probe/diagnosis-write").header("Authorization", "Bearer " + access))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("正例（ADR-0053）：sys_menu.status=0 的权限码仍必须被加载（menu.status 只管前端渲染）")
    void shouldStillLoadPermsOfDisabledMenuRow() throws Exception {
        createBcryptUser(9007L, "it_tech3", "TECH");
        jdbc.update("""
                INSERT INTO sys_menu (id, parent_id, name, path, perm_code, menu_type, sort_no, status,
                                      created_by, updated_by)
                VALUES (9101, NULL, 'IT 停用菜单', '/it-probe', 'it:probe:disabled', 3, 999, 0, 'it', 'it')
                """);
        jdbc.update("INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by) VALUES (?, 9101, 'it', 'it')",
                roleId("TECH"));

        String access = login("it_tech3", TEST_PASSWORD);
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.perms", hasItem("it:probe:disabled")))
                .andExpect(jsonPath("$.data.perms", hasItem("diagnosis:write")));
    }

    @Test
    @DisplayName("CUSTOMER 主体不会自动获得内部员工角色：perms 恰为 2 个 *:self，且探针 403")
    void shouldNotGrantStaffRolesToCustomerSubject() throws Exception {
        jdbc.update("""
                INSERT INTO customer (id, name, phone, deleted_at, created_by, updated_by)
                VALUES (9100, '测试客户', '13800009999', NULL, 'it', 'it')
                """);
        AuthPrincipal customer = new AuthPrincipal(AuthPrincipal.PTYPE_CUSTOMER, 9100L, null, null, null,
                List.of(), Set.of("order:read:self", "order:create:self"), null);
        String token = jwtService.issueAccess(customer);

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ptype").value("CUSTOMER"))
                .andExpect(jsonPath("$.data.customerId").value(9100))
                .andExpect(jsonPath("$.data.phoneMasked").value("138****9999"))
                .andExpect(jsonPath("$.data.perms", hasSize(2)))
                .andExpect(jsonPath("$.data.perms", containsInAnyOrder("order:read:self", "order:create:self")))
                .andExpect(jsonPath("$.data.roles").doesNotExist());

        mvc.perform(get("/probe/diagnosis-write").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("不可信字段：登录体里带 role -> 400（不静默忽略）")
    void shouldRejectUnknownLoginFields() throws Exception {
        createBcryptUser(9008L, "it_cs2", "CS");
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_cs2\",\"password\":\"" + TEST_PASSWORD + "\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    @DisplayName("refresh 轮换：新旧 refresh 的 jti 不同，新 access 可用")
    void shouldRotateRefreshToken() throws Exception {
        createBcryptUser(9009L, "it_cs3", "CS");
        MvcResult loginResult = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_cs3\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        String body = loginResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String refresh1 = JsonPath.read(body, "$.data.refreshToken");

        MvcResult refreshResult = mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refresh1 + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        String body2 = refreshResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String refresh2 = JsonPath.read(body2, "$.data.refreshToken");
        String access2 = JsonPath.read(body2, "$.data.accessToken");

        assertThat(jwtService.parse(refresh1, JwtService.TYP_REFRESH).jti())
                .isNotEqualTo(jwtService.parse(refresh2, JwtService.TYP_REFRESH).jti());
        assertThat(jwtService.parse(refresh1, JwtService.TYP_REFRESH).sid())
                .isNotNull().isEqualTo(jwtService.parse(refresh2, JwtService.TYP_REFRESH).sid());

        mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refresh1 + "\"}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + access2))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("把 access 当 refresh 用 -> 401（typ 不符）")
    void shouldRejectAccessTokenAsRefresh() throws Exception {
        createBcryptUser(9010L, "it_cs4", "CS");
        String access = login("it_cs4", TEST_PASSWORD);
        mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + access + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("过期 refresh -> 401（契约 §2.1 refresh ⑬ shouldRejectExpiredRefresh）")
    void shouldRejectExpiredRefresh() throws Exception {
        SecretKey key = Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8));
        String expiredRefresh = Jwts.builder()
                .subject("9013").id(UUID.randomUUID().toString())
                .claim("ptype", "STAFF").claim("roles", List.of("TECH"))
                .claim("perms", List.of("diagnosis:write")).claim("branchId", 1).claim("typ", "refresh")
                .issuedAt(new Date(System.currentTimeMillis() - 120_000L))
                .expiration(new Date(System.currentTimeMillis() - 60_000L))
                .signWith(key, Jwts.SIG.HS256).compact();

        mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + expiredRefresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @DisplayName("停用主体的 refresh -> 401（契约 §2.1 refresh ⑬ shouldRejectRefreshOfDisabledUser）")
    void shouldRejectRefreshOfDisabledUser() throws Exception {
        // 账号建出来就是 status=0（无法登录），因此按同一签发表手工签发一支合法 refresh
        createUser(9014L, "it_refresh_disabled", encoder.encode(TEST_PASSWORD), "TECH", 0);
        AuthPrincipal disabled = new AuthPrincipal(AuthPrincipal.PTYPE_STAFF, 9014L, "it_refresh_disabled", "IT",
                1L, List.of("TECH"), Set.of("diagnosis:write"), null);
        String refresh = jwtService.issueRefresh(disabled);

        mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @DisplayName("把 refresh 当 access 用 -> 401（反方向互换，QA115-D03）")
    void shouldRejectRefreshAsAccess() throws Exception {
        createBcryptUser(9015L, "it_cs6", "CS");
        MvcResult loginResult = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_cs6\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        String body = loginResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String refresh = JsonPath.read(body, "$.data.refreshToken");

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + refresh))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @DisplayName("logout 拒绝 allDevices，当前会话保持有效")
    void shouldRejectAllDevicesOnLogout() throws Exception {
        createBcryptUser(9017L, "it_logout_fields", "CS");
        String access = login("it_logout_fields", TEST_PASSWORD);
        mvc.perform(post("/auth/logout").header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"allDevices\":true}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + access)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("logout 撤销当前会话的双令牌，其他登录独立可用")
    void shouldRevokeOnlyCurrentSessionOnLogout() throws Exception {
        createBcryptUser(9011L, "it_cs5", "CS");
        MvcResult first = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_cs5\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        String body = first.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String access = JsonPath.read(body, "$.data.accessToken");
        String refresh = JsonPath.read(body, "$.data.refreshToken");
        String other = login("it_cs5", TEST_PASSWORD);
        assertThat(jwtService.parse(access, JwtService.TYP_ACCESS).sid())
                .isNotEqualTo(jwtService.parse(other, JwtService.TYP_ACCESS).sid());
        mvc.perform(post("/auth/logout").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refresh + "\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + other))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("迁移前无 sid/ver 的员工双令牌必须重新登录")
    void shouldRejectLegacyStaffTokens() throws Exception {
        createBcryptUser(9016L, "it_legacy_staff", "TECH");
        AuthPrincipal legacy = new AuthPrincipal(AuthPrincipal.PTYPE_STAFF, 9016L, "it_legacy_staff",
                "IT", 1L, List.of("TECH"), Set.of("diagnosis:write"), null);
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + jwtService.issueAccess(legacy)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + jwtService.issueRefresh(legacy) + "\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + login("it_legacy_staff", TEST_PASSWORD)))
                .andExpect(status().isOk());
    }
}
