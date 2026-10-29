package com.wxxm.it;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审计行的**真实路径**回归护栏（QA115-D01 / QA115-D02 的契约 §2.1 ⑫）。
 *
 * <p>与 `unit/LogoutAuditTest` 的分工：单测只钉"格式化 + 脱敏"，本类走**完整链路**
 * （真实登录 -> 真实 `AuthService.logout()` / `refresh()` -> 真实 `LoggingAuditRecorder`），
 * 用 Logback `ListAppender` 挂在 `wxxm.audit` 上捕获实际输出行。缺了这一层，`AuthService` 里把
 * `actor` 传回 null 也不会红。
 *
 * <p>夹具纪律：自建 `it*` 账号 + `@Transactional` 回滚，不修改任何种子行。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Tag("it")
@EnabledIfEnvironmentVariable(named = "DB_PASSWORD", matches = ".+", disabledReason = "未设置 DB_PASSWORD，跳过集成测试")
class AuthAuditIT {

    /** 公开测试口令（仅测试夹具，与演示口令严格分层，ADR-0047）。 */
    private static final String TEST_PASSWORD = "ItTestPassw0rd!2026";
    private static final String AUDIT_LOGGER = "wxxm.audit";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;

    // ---------------------------------------------------------------- fixtures

    private void createBcryptUser(long id, String username, String roleCode) {
        jdbc.update("""
                INSERT INTO sys_user (id, username, password_hash, real_name, phone, branch_id, status, deleted_at,
                                      created_by, updated_by)
                VALUES (?, ?, ?, ?, NULL, 1, 1, NULL, 'it', 'it')
                """, id, username, encoder.encode(TEST_PASSWORD), "IT " + username);
        Long roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE code = ?", Long.class, roleCode);
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES (?, ?, 'it', 'it')",
                id, roleId);
    }

    private String loginBody(String username) throws Exception {
        MvcResult result = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static ListAppender<ILoggingEvent> attachAuditAppender() {
        Logger logger = (Logger) LoggerFactory.getLogger(AUDIT_LOGGER);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private static void detachAuditAppender(ListAppender<ILoggingEvent> appender) {
        ((Logger) LoggerFactory.getLogger(AUDIT_LOGGER)).detachAppender(appender);
    }

    private static String firstLineContaining(ListAppender<ILoggingEvent> appender, String token) {
        return appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.contains(token))
                .findFirst()
                .orElseThrow(() -> new AssertionError("未捕获到含 '" + token + "' 的审计行"));
    }

    // ---------------------------------------------------------------- tests

    @Test
    @DisplayName("真实 logout 的审计行：actor 非 null、含 userId 与 jti（QA115-D01）")
    void shouldAuditLogoutWithActorAndUserId() throws Exception {
        createBcryptUser(9301L, "it_audit_logout", "CS");
        String access = JsonPath.read(loginBody("it_audit_logout"), "$.data.accessToken");

        ListAppender<ILoggingEvent> appender = attachAuditAppender();
        try {
            mvc.perform(post("/auth/logout").header("Authorization", "Bearer " + access))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0));
        } finally {
            detachAuditAppender(appender);
        }

        String line = firstLineContaining(appender, "action=auth.logout");
        assertThat(line).contains("actor=STAFF:9301");
        assertThat(line).doesNotContain("actor=null");
        assertThat(line).contains("userId=9301");
        assertThat(line).contains("jti=");
        assertThat(line).contains("ip=");
        // target 不再留空（契约要求可追溯到"谁登出"）
        assertThat(line).contains("target=STAFF:9301");
    }

    @Test
    @DisplayName("真实 refresh 的审计行：含 userId、oldJti、newJti（QA115-D01 后半）")
    void shouldAuditRefreshWithUserIdAndNewJti() throws Exception {
        createBcryptUser(9302L, "it_audit_refresh", "CS");
        String refreshToken = JsonPath.read(loginBody("it_audit_refresh"), "$.data.refreshToken");

        ListAppender<ILoggingEvent> appender = attachAuditAppender();
        try {
            mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0));
        } finally {
            detachAuditAppender(appender);
        }

        String line = firstLineContaining(appender, "newJti=");
        assertThat(line).contains("action=auth.refresh");
        assertThat(line).contains("userId=9302");
        assertThat(line).contains("oldJti=");
        assertThat(line).contains("ip=");
    }
}
