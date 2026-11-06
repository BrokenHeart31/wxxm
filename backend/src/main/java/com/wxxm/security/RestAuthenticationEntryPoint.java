package com.wxxm.security;

import com.wxxm.common.ApiCode;
import com.wxxm.service.account.AccountStatusChecker;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 未认证：真实 HTTP 401 + JSON（不跳转 HTML 登录页）。
 *
 * <p><b>授权代次失效</b>（`P6` 二轮 / `ADR-0081`）：令牌验签与过期都正常，但库内授权代次已变
 * （角色授权被改、角色被调、网点变更、口令重置、账号被强制下线）。此时仅回 401 会让前端
 * 误以为"只是过期了"，触发自动续期——而续期会拿到**新权限**，用户看到的界面与操作范围
 * 就在无提示的情况下变了。因此本出口在响应头写 `X-Auth-Reason: AUTH_VERSION_CHANGED`，
 * 前端据此**跳过续期**、清会话、提示重新登录。
 *
 * <p>用响应头而不是响应体：前端 `send()` 在 401 分支只读 headers 就决定是否续期，
 * 不必消费响应体（消费后无法再读）。
 */
@Component
public class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

    /** 响应头名（前端契约，勿随意改名）。 */
    public static final String HEADER_AUTH_REASON = "X-Auth-Reason";
    /** 授权代次变化。 */
    public static final String REASON_VERSION_CHANGED = "AUTH_VERSION_CHANGED";

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        if (Boolean.TRUE.equals(request.getAttribute(AccountStatusChecker.ATTR_STALE))) {
            response.setHeader(HEADER_AUTH_REASON, REASON_VERSION_CHANGED);
            JsonErrorWriter.write(response, HttpServletResponse.SC_UNAUTHORIZED, ApiCode.UNAUTHORIZED,
                    "权限已变更，请重新登录");
            return;
        }
        JsonErrorWriter.write(response, HttpServletResponse.SC_UNAUTHORIZED, ApiCode.UNAUTHORIZED, "未认证或登录已过期");
    }
}
