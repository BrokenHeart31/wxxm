package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.UnauthorizedException;
import com.wxxm.dto.LoginRequest;
import com.wxxm.dto.RefreshTokenRequest;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.AuthService;
import com.wxxm.vo.LoginResponse;
import com.wxxm.vo.TokenPairResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 认证端点（api-spec 第 2 节，路径前缀由 server.servlet.context-path=/api 提供）。 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public R<LoginResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        rejectUnknownFields(request.hasUnknownFields(), request.unknownFieldNames());
        return R.ok(authService.login(request, clientIp(http)));
    }

    @PostMapping("/refresh")
    public R<TokenPairResponse> refresh(@Valid @RequestBody RefreshTokenRequest request, HttpServletRequest http) {
        return R.ok(authService.refresh(request.getRefreshToken(), clientIp(http)));
    }

    @GetMapping("/me")
    public R<Object> me(@AuthenticationPrincipal AuthPrincipal principal) {
        if (principal == null) {
            throw new UnauthorizedException();
        }
        return R.ok(authService.me(principal));
    }

    @PostMapping("/logout")
    public R<Void> logout(@AuthenticationPrincipal AuthPrincipal principal,
                          @RequestBody(required = false) String rawBody, HttpServletRequest http) {
        com.wxxm.common.JsonBody.rejectUnknown(com.wxxm.common.JsonBody.object(rawBody),
                java.util.Set.of(), "请求体");
        authService.logout(principal, clientIp(http));
        return R.ok();
    }

    /** 契约禁止字段一律 400（不静默忽略，避免"客户端以为生效"）。 */
    private static void rejectUnknownFields(boolean hasUnknown, Iterable<String> names) {
        if (!hasUnknown) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        names.forEach(n -> {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(n);
        });
        throw new BadRequestException("请求包含不允许的字段：" + sb);
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr();
    }
}
