package com.wxxm.slice;

import com.wxxm.common.exception.BizKeyConflictException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.KeyReusedException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.common.handler.GlobalExceptionHandler;
import com.wxxm.config.TraceIdFilter;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.JwtAuthenticationFilter;
import com.wxxm.security.JwtService;
import com.wxxm.security.RestAccessDeniedHandler;
import com.wxxm.security.RestAuthenticationEntryPoint;
import com.wxxm.security.SecurityConfig;
import com.wxxm.mapper.AuthSessionMapper;
import com.wxxm.service.account.AccountStatusChecker;
import org.junit.jupiter.api.BeforeEach;
import com.wxxm.support.ErrorProbeController;
import com.wxxm.support.ErrorProbeService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 统一错误映射切片测试（mock service 抛各类异常 -> HTTP 状态 + code）。
 *
 * <p>八条清单（验收标准第 5 项）：
 * 1) ConflictException(4106) -> 409；2) KeyReusedException(4202) -> 422 + data.reason；
 * 3) BusinessException(4101) -> 200 + code=4101；4) 参数校验 -> 400；
 * 5) 未认证 -> 401；6) 已认证无权限 -> 403；7) 资源不存在 -> 404；
 * 8) 未知异常 -> 500 且不泄露 SQL/密钥/堆栈。
 *
 * <p>身份一律用**真令牌**（同一个 JwtService 签发 + 真过滤器解析），不用 @WithMockUser：
 * 否则测的是测试框架的上下文传播，不是产品的鉴权链路。
 */
@WebMvcTest(controllers = ErrorProbeController.class)
@Import({GlobalExceptionHandler.class, TraceIdFilter.class, SecurityConfig.class, JwtService.class,
        JwtAuthenticationFilter.class, RestAuthenticationEntryPoint.class, RestAccessDeniedHandler.class})
@TestPropertySource(properties = "wxxm.security.jwt-secret=unit-test-secret-key-0123456789abcdef")
@ActiveProfiles("slice")
class AuthErrorMappingTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private ErrorProbeService probeService;

    @MockitoBean
    private AccountStatusChecker statusChecker;

    @MockitoBean
    private AuthSessionMapper sessions;

    @BeforeEach
    void activeSessionFixture() {
        given(statusChecker.freshState(1L)).willReturn(new AccountStatusChecker.State(true, "u0r0"));
        given(sessions.countActive("slice-session", 1L)).willReturn(1);
    }

    private static AuthPrincipal principal(String... perms) {
        return new AuthPrincipal(AuthPrincipal.PTYPE_STAFF, 1L, "tester", "测试员", 1L,
                List.of("TECH"), Set.of(perms), null, "u0r0", "slice-session");
    }

    private String bearer(String... perms) {
        return "Bearer " + jwtService.issueAccess(principal(perms));
    }

    private MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder builder, String... perms) {
        return builder.header(HttpHeaders.AUTHORIZATION, bearer(perms));
    }

    @Test
    @DisplayName("1) ConflictException(4106) -> HTTP 409 + code=4106")
    void shouldMapConflictTo409() throws Exception {
        given(probeService.conflict()).willThrow(new ConflictException("版本已过期"));
        mvc.perform(authed(get("/test/conflict"), "diagnosis:write"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(4106));
    }

    @Test
    @DisplayName("2) KeyReusedException(4202) -> HTTP 422 + data.reason")
    void shouldMapKeyReusedTo422() throws Exception {
        given(probeService.keyReused()).willThrow(new KeyReusedException("幂等键已用于不同请求"));
        mvc.perform(authed(get("/test/key-reused"), "diagnosis:write"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(4202))
                .andExpect(jsonPath("$.data.reason").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    @DisplayName("2b) BizKeyConflictException(4202) -> HTTP 422 + data.reason=BIZ_KEY_CONFLICT")
    void shouldMapBizKeyConflictTo422() throws Exception {
        given(probeService.bizKeyConflict()).willThrow(new BizKeyConflictException("业务键已被参数不同的流水占用"));
        mvc.perform(authed(get("/test/biz-key-conflict"), "diagnosis:write"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(4202))
                .andExpect(jsonPath("$.data.reason").value("BIZ_KEY_CONFLICT"));
    }

    @Test
    @DisplayName("2c) ConcurrentInsertConflictException(4202) -> HTTP 409 + data.reason=CONCURRENT_INSERT_CONFLICT")
    void shouldMapConcurrentInsertTo409() throws Exception {
        given(probeService.concurrentInsert()).willThrow(
                new ConcurrentInsertConflictException("相同业务键的流水已由并发请求写入"));
        mvc.perform(authed(get("/test/concurrent-insert"), "diagnosis:write"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(4202))
                .andExpect(jsonPath("$.data.reason").value("CONCURRENT_INSERT_CONFLICT"));
    }

    @Test
    @DisplayName("3) BusinessException(4101) -> HTTP 200 + code=4101（两层语义）")
    void shouldMapBusinessRejectionTo200() throws Exception {
        given(probeService.business()).willThrow(new BusinessException(4101, "当前状态无此动作"));
        mvc.perform(authed(get("/test/business"), "diagnosis:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4101));
    }

    @Test
    @DisplayName("4) 参数校验失败 -> 真实 HTTP 400")
    void shouldMapValidationTo400() throws Exception {
        mvc.perform(authed(post("/test/validation"), "diagnosis:write")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    @DisplayName("5) 未认证 -> 真实 HTTP 401（不是 200 包 code）")
    void shouldMapUnauthenticatedTo401() throws Exception {
        mvc.perform(get("/test/secure"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @DisplayName("6) 已认证但无 diagnosis:write -> 真实 HTTP 403")
    void shouldMapAccessDeniedTo403() throws Exception {
        mvc.perform(authed(get("/test/secure"), "order:read"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("7) 资源不存在 -> HTTP 404 且是 JSON")
    void shouldMapNotFoundTo404() throws Exception {
        given(probeService.notFound()).willThrow(new NotFoundException("工单不存在"));
        mvc.perform(authed(get("/test/not-found"), "diagnosis:write"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    @DisplayName("8) 未知异常 -> HTTP 500，响应体不含 SQL / 密钥 / 堆栈，只有 traceId")
    void shouldMapUnknownExceptionTo500WithoutLeaking() throws Exception {
        given(probeService.boom()).willThrow(new IllegalStateException(
                "SQL: SELECT * FROM sys_user WHERE password_hash='$2a$10$leak'; key=secret"));
        mvc.perform(authed(get("/test/boom"), "diagnosis:write"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.data.traceId").exists())
                .andExpect(jsonPath("$.msg", not(containsString("SQL"))))
                .andExpect(jsonPath("$.msg", not(containsString("secret"))))
                .andExpect(jsonPath("$.data.traceId", not(containsString("leak"))));
    }

    @Test
    @DisplayName("附加：合法令牌访问受保护端点 -> 200（证明切片里的链路是通的）")
    void shouldAllowWithRequiredAuthority() throws Exception {
        mvc.perform(authed(get("/test/secure"), "diagnosis:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }
}
