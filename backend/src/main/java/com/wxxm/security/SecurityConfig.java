package com.wxxm.security;

import com.wxxm.config.WxxmSecurityProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * 认证与授权基础设施。
 *
 * <p>口径：无状态 JWT；401/403 由 EntryPoint / AccessDeniedHandler 返回**真实 HTTP 状态码**；
 * 方法级鉴权由 @EnableMethodSecurity + @PreAuthorize 承担（层 2 鉴权链路，T-P104）。
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties(WxxmSecurityProperties.class)
public class SecurityConfig {

    /** 允许匿名访问的端点（api-spec 第 2 节：login / refresh 匿名；health 为运维端点）。 */
    private static final String[] PUBLIC_PATHS = {
            "/auth/login", "/auth/refresh", "/health"
    };

    @Bean
    public PasswordEncoder passwordEncoder() {
        // 全项目唯一口令编码器（ADR-0047 第 4 条）：BCrypt，strength 10
        return new BCryptPasswordEncoder(10);
    }

    /**
     * 关键：JwtAuthenticationFilter 是 @Component，Boot 会把它**再**注册成一个普通 servlet 过滤器。
     * 那样它会先执行一次，OncePerRequestFilter 的 already-filtered 标记会让安全链内的第二次执行被跳过，
     * 结果 SecurityContextHolderFilter 清空上下文后没人再写入身份 -> 所有受保护端点恒 401。
     * 因此显式关闭自动注册，只保留安全链内的那一次。
     */
    @Bean
    public FilterRegistrationBean<JwtAuthenticationFilter> jwtAuthenticationFilterRegistration(
            JwtAuthenticationFilter filter) {
        FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   JwtAuthenticationFilter jwtAuthenticationFilter,
                                                   RestAuthenticationEntryPoint entryPoint,
                                                   RestAccessDeniedHandler accessDeniedHandler) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
