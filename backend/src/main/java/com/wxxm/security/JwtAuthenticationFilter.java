package com.wxxm.security;

import com.wxxm.service.account.AccountStatusChecker;
import com.wxxm.mapper.AuthSessionMapper;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Bearer 令牌解析：成功则写入 SecurityContext；失败保持匿名（由 EntryPoint 统一 401）。
 *
 * <p>只接受 typ=access 的令牌；refresh token 不能用于访问任何受保护端点。
 * 员工权限码来自签名 claims，并实时校验授权代次与会话（ADR-0097）。
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final AccountStatusChecker accountStatusChecker;
    private final AuthSessionMapper authSessionMapper;

    public JwtAuthenticationFilter(JwtService jwtService, AccountStatusChecker accountStatusChecker,
                                   AuthSessionMapper authSessionMapper) {
        this.jwtService = jwtService;
        this.accountStatusChecker = accountStatusChecker;
        this.authSessionMapper = authSessionMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String raw = header.substring(BEARER_PREFIX.length()).trim();
            try {
                AuthPrincipal principal = jwtService.parse(raw, JwtService.TYP_ACCESS);
                // 员工授权代次与 sid 实时校验，避免缓存窗口内复用撤销的令牌。
                if (principal.isStaff()) {
                    AccountStatusChecker.State state = accountStatusChecker.freshState(principal.id());
                    if (!state.active()) {
                        SecurityContextHolder.clearContext();
                        chain.doFilter(request, response);
                        return;
                    }
                    String tokenVersion = principal.authVersion();
                    if (tokenVersion == null || !tokenVersion.equals(state.version())
                            || principal.sid() == null
                            || authSessionMapper.countActive(principal.sid(), principal.id()) != 1) {
                        request.setAttribute(AccountStatusChecker.ATTR_STALE, Boolean.TRUE);
                        SecurityContextHolder.clearContext();
                        chain.doFilter(request, response);
                        return;
                    }
                }
                List<SimpleGrantedAuthority> authorities = principal.perms().stream()
                        .map(SimpleGrantedAuthority::new)
                        .toList();
                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(principal, null, authorities);
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authentication);
            } catch (JwtException | IllegalArgumentException ex) {
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(request, response);
    }
}
