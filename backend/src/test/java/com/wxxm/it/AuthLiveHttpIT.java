package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实 HTTP（真 socket + 真 Tomcat + 真 /api context-path）验证。
 *
 * <p>与 MockMvc 的区别：请求真的经过 servlet 容器与安全过滤器链，状态码是协议层的真状态码；
 * 同时验证 server.servlet.context-path=/api 是否真的生效（MockMvc 不覆盖这一层）。
 *
 * <p>夹具必须**提交**（服务端在另一个线程/连接上，读不到未提交事务），因此在 @AfterEach 显式清理。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Tag("it")
@EnabledIfEnvironmentVariable(named = "DB_PASSWORD", matches = ".+", disabledReason = "未设置 DB_PASSWORD，跳过集成测试")
class AuthLiveHttpIT {

    private static final String TEST_PASSWORD = "ItTestPassw0rd!2026";

    @Autowired
    private Environment environment;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private PlatformTransactionManager txManager;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private int port() {
        return Integer.parseInt(environment.getProperty("local.server.port"));
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(txManager);
    }

    private void commitUser(long id, String username, String hash, String roleCode) {
        tx().execute(status -> {
            jdbc.update("""
                    INSERT INTO sys_user (id, username, password_hash, real_name, branch_id, status, deleted_at,
                                          created_by, updated_by)
                    VALUES (?, ?, ?, 'IT Live', 1, 1, NULL, 'it', 'it')
                    """, id, username, hash);
            Long roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE code = ?", Long.class, roleCode);
            jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES (?, ?, 'it', 'it')",
                    id, roleId);
            return null;
        });
    }

    @org.junit.jupiter.api.BeforeEach
    void requireIsolatedSchema() {
        IsolatedSchemaGuard.require(jdbc, getClass().getSimpleName());
    }

    @AfterEach
    void cleanFixtures() {
        tx().execute(status -> {
            IsolatedSchemaGuard.require(jdbc, getClass().getSimpleName());
            jdbc.update("DELETE s FROM sys_auth_session s JOIN sys_user u ON u.id=s.user_id "
                    + "WHERE u.username LIKE 'itlive\\_%'");
            jdbc.update("""
                    DELETE ur FROM sys_user_role ur JOIN sys_user u ON u.id = ur.user_id
                     WHERE u.username LIKE 'itlive\\_%'
                    """);
            jdbc.update("DELETE FROM sys_user WHERE username LIKE 'itlive\\_%'");
            jdbc.update("DELETE FROM customer WHERE id = 9100");
            return null;
        });
    }

    private HttpResponse<String> call(String method, String path, String json, String token) throws Exception {
        String url = "http://127.0.0.1:" + port() + "/api" + path;
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15));
        if (json != null) {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private String loginToken(String username, String password) throws Exception {
        HttpResponse<String> response = call("POST", "/auth/login",
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}", null);
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonPath.read(response.body(), "$.data.accessToken");
    }

    @Test
    @DisplayName("真 socket：登录 200 + /auth/me 200（含 diagnosis:write），且 /api 前缀生效")
    void shouldServeLoginAndMeOverRealHttp() throws Exception {
        commitUser(9101L, "itlive_tech", encoder.encode(TEST_PASSWORD), "TECH");

        HttpResponse<String> login = call("POST", "/auth/login",
                "{\"username\":\"itlive_tech\",\"password\":\"" + TEST_PASSWORD + "\"}", null);
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.headers().firstValue("Content-Type").orElse("")).contains("application/json");
        assertThat((Integer) JsonPath.read(login.body(), "$.code")).isZero();

        String token = JsonPath.read(login.body(), "$.data.accessToken");
        HttpResponse<String> me = call("GET", "/auth/me", null, token);
        assertThat(me.statusCode()).isEqualTo(200);
        List<String> perms = JsonPath.read(me.body(), "$.data.perms");
        assertThat(perms).contains("diagnosis:write");

        HttpResponse<String> probe = call("GET", "/probe/diagnosis-write", null, token);
        assertThat(probe.statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("真 socket：无 Token -> 真实 HTTP 401；伪 Token -> 401")
    void shouldReturnReal401WithoutValidToken() throws Exception {
        HttpResponse<String> noToken = call("GET", "/auth/me", null, null);
        assertThat(noToken.statusCode()).isEqualTo(401);
        assertThat(noToken.headers().firstValue("Content-Type").orElse("")).contains("application/json");

        HttpResponse<String> badToken = call("GET", "/auth/me", null, "not-a-real-token");
        assertThat(badToken.statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("真 socket：占位口令 CHANGE_ME -> 真实 HTTP 401")
    void shouldReturnReal401ForPlaceholderPassword() throws Exception {
        commitUser(9102L, "itlive_placeholder", "CHANGE_ME", "TECH");
        HttpResponse<String> response = call("POST", "/auth/login",
                "{\"username\":\"itlive_placeholder\",\"password\":\"CHANGE_ME\"}", null);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat((Integer) JsonPath.read(response.body(), "$.code")).isEqualTo(401);
    }

    @Test
    @DisplayName("真 socket：FIN 调需 diagnosis:write 的探针 -> 真实 HTTP 403")
    void shouldReturnReal403ForFinOnProbe() throws Exception {
        commitUser(9103L, "itlive_fin", encoder.encode(TEST_PASSWORD), "FIN");
        String token = loginToken("itlive_fin", TEST_PASSWORD);

        HttpResponse<String> probe = call("GET", "/probe/diagnosis-write", null, token);
        assertThat(probe.statusCode()).isEqualTo(403);
        assertThat((Integer) JsonPath.read(probe.body(), "$.code")).isEqualTo(403);

        HttpResponse<String> me = call("GET", "/auth/me", null, token);
        List<String> perms = JsonPath.read(me.body(), "$.data.perms");
        assertThat(perms).doesNotContain("quote:confirm").contains("finance:refund");
    }

    @Test
    @DisplayName("真 socket：CUSTOMER 令牌访问后台探针 -> 403（主体类型不自动获得员工角色）")
    void shouldReturnReal403ForCustomerSubject() throws Exception {
        tx().execute(status -> {
            jdbc.update("""
                    INSERT INTO customer (id, name, phone, deleted_at, created_by, updated_by)
                    VALUES (9100, '真机测试客户', '13800009999', NULL, 'it', 'it')
                    """);
            return null;
        });
        AuthPrincipal customer = new AuthPrincipal(AuthPrincipal.PTYPE_CUSTOMER, 9100L, null, null, null,
                List.of(), Set.of("order:read:self", "order:create:self"), null);
        String token = jwtService.issueAccess(customer);

        HttpResponse<String> me = call("GET", "/auth/me", null, token);
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(me.body(), "$.data.ptype")).isEqualTo("CUSTOMER");
        assertThat((List<String>) JsonPath.read(me.body(), "$.data.perms")).hasSize(2);

        HttpResponse<String> probe = call("GET", "/probe/diagnosis-write", null, token);
        assertThat(probe.statusCode()).isEqualTo(403);
    }

    @Test
    @DisplayName("真 socket：健康检查 200；未知路径 -> JSON 404（不是 HTML）")
    void shouldServeHealthAndJson404() throws Exception {
        HttpResponse<String> health = call("GET", "/health", null, null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(health.body(), "$.data.status")).isEqualTo("UP");
        assertThat((String) JsonPath.read(health.body(), "$.data.database")).isEqualTo("UP");

        commitUser(9104L, "itlive_cs", encoder.encode(TEST_PASSWORD), "CS");
        String token = loginToken("itlive_cs", TEST_PASSWORD);
        HttpResponse<String> missing = call("GET", "/no-such-route", null, token);
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.headers().firstValue("Content-Type").orElse("")).contains("application/json");
        assertThat((Integer) JsonPath.read(missing.body(), "$.code")).isEqualTo(404);
    }
    @Test
    @DisplayName("真 socket：同一 refresh 并发重放恰有一支成功")
    void shouldRotateRefreshExactlyOnceOverRealHttp() throws Exception {
        commitUser(9104L, "itlive_rotate", encoder.encode(TEST_PASSWORD), "CS");
        HttpResponse<String> login = call("POST", "/auth/login",
                "{\"username\":\"itlive_rotate\",\"password\":\"" + TEST_PASSWORD + "\"}", null);
        assertThat(login.statusCode()).isEqualTo(200);
        String refresh = JsonPath.read(login.body(), "$.data.refreshToken");
        String body = "{\"refreshToken\":\"" + refresh + "\"}";
        java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<HttpResponse<String>> attempt = () -> {
                gate.await();
                return call("POST", "/auth/refresh", body, null);
            };
            var first = executor.submit(attempt);
            var second = executor.submit(attempt);
            gate.countDown();
            var a = first.get(20, java.util.concurrent.TimeUnit.SECONDS);
            var b = second.get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(List.of(a.statusCode(), b.statusCode())).containsExactlyInAnyOrder(200, 401);
            String next = JsonPath.read(a.statusCode() == 200 ? a.body() : b.body(), "$.data.refreshToken");
            assertThat(call("POST", "/auth/refresh", "{\"refreshToken\":\"" + next + "\"}", null).statusCode()).isEqualTo(200);
        } finally {
            executor.shutdownNow();
        }
    }

}
