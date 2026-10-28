package com.wxxm.security;

import com.wxxm.common.ApiCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/** 未认证：真实 HTTP 401 + JSON（不跳转 HTML 登录页）。 */
@Component
public class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        JsonErrorWriter.write(response, HttpServletResponse.SC_UNAUTHORIZED, ApiCode.UNAUTHORIZED, "未认证或登录已过期");
    }
}
