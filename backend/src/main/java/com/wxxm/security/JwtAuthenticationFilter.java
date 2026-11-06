package com.wxxm.security;

import com.wxxm.service.account.AccountStatusChecker;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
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
 * 权限码来自令牌 claims（无状态 JWT 的既定口径，最坏 30 分钟吊销延迟，
 * 见 api-spec 第 2 节已知限制与 ADR-0048）。
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    /**
     * 用 {@link ObjectProvider} 而不是硬依赖：切片测试（@WebMvcTest）只装配 SecurityConfig +
     * 本过滤器，没有 service 层；硬依赖会让 11 个切片用例起不来。完整上下文里它一定存在，
     * 此时账号状态校验照常生效。
     */
    private final ObjectProvider<AccountStatusChecker> accountStatusChecker;

    public JwtAuthenticationFilter(JwtService jwtService, ObjectProvider<AccountStatusChecker> accountStatusChecker) {
        this.jwtService = jwtService;
        this.accountStatusChecker = accountStatusChecker;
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
                // 停用/删除的账号不能继续用未过期的令牌；同时校验授权代次（P6 二轮 / ADR-0081）。
                // 缓存 3s：本进程写操作会主动失效，多实例最坏 3s 收敛。
                AccountStatusChecker checker = accountStatusChecker.getIfAvailable();
                if (checker != null && principal.isStaff()) {
                    AccountStatusChecker.State state = checker.state(principal.id());
                    if (!state.active()) {
                        SecurityContextHolder.clearContext();
                        chain.doFilter(request, response);
                        return;
                    }
                    String tokenVersion = principal.authVersion();
                    // tokenVersion == null：本机制上线前签发的旧令牌（兼容窗口 ≤ 一个 access TTL）。
                    // 新签发的令牌一定带 ver，因此"改权限后旧令牌失效"对它们即时成立。
                    if (tokenVersion != null && state.version() != null
                            && !tokenVersion.equals(state.version())) {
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
