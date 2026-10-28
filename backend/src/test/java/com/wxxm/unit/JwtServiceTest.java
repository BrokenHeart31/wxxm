package com.wxxm.unit;

import com.wxxm.config.WxxmSecurityProperties;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.JwtService;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** JWT 签发/校验口径（ADR-0048）。 */
class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-key-0123456789abcdef";
    private static final String OTHER_SECRET = "another-secret-key-0123456789abcdefgh";

    private static WxxmSecurityProperties props(String secret, long accessTtl, long refreshTtl) {
        WxxmSecurityProperties p = new WxxmSecurityProperties();
        p.setJwtSecret(secret);
        p.setAccessTtlSeconds(accessTtl);
        p.setRefreshTtlSeconds(refreshTtl);
        return p;
    }

    private static AuthPrincipal tech() {
        return new AuthPrincipal(AuthPrincipal.PTYPE_STAFF, 4L, "tech01", "演示技师", 1L,
                List.of("TECH"), Set.of("diagnosis:write", "order:read"), null);
    }

    @Test
    @DisplayName("签发 -> 解析：claims 完整且角色/权限不丢失")
    void shouldRoundTripClaims() {
        JwtService service = new JwtService(props(SECRET, 1800, 604800));
        String token = service.issueAccess(tech());

        AuthPrincipal parsed = service.parse(token, JwtService.TYP_ACCESS);

        assertThat(parsed.ptype()).isEqualTo(AuthPrincipal.PTYPE_STAFF);
        assertThat(parsed.id()).isEqualTo(4L);
        assertThat(parsed.branchId()).isEqualTo(1L);
        assertThat(parsed.roles()).containsExactly("TECH");
        assertThat(parsed.perms()).containsExactlyInAnyOrder("diagnosis:write", "order:read");
        assertThat(parsed.jti()).isNotBlank();
    }

    @Test
    @DisplayName("密钥不足 32 字节 -> 构造即失败（拒绝不安全默认值）")
    void shouldRejectShortSecret() {
        assertThatThrownBy(() -> new JwtService(props("too-short", 1800, 604800)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32");
    }

    @Test
    @DisplayName("access 令牌不能当 refresh 用（typ 必须匹配）")
    void shouldRejectTypMismatch() {
        JwtService service = new JwtService(props(SECRET, 1800, 604800));
        String access = service.issueAccess(tech());

        assertThatThrownBy(() -> service.parse(access, JwtService.TYP_REFRESH))
                .isInstanceOf(JwtException.class);
    }

    @Test
    @DisplayName("换密钥签发的令牌验签失败")
    void shouldRejectForeignSignature() {
        JwtService a = new JwtService(props(SECRET, 1800, 604800));
        JwtService b = new JwtService(props(OTHER_SECRET, 1800, 604800));

        assertThatThrownBy(() -> b.parse(a.issueAccess(tech()), JwtService.TYP_ACCESS))
                .isInstanceOf(JwtException.class);
    }

    @Test
    @DisplayName("过期令牌被拒绝（真实 1 秒 TTL）")
    void shouldRejectExpiredToken() throws InterruptedException {
        JwtService service = new JwtService(props(SECRET, 1, 1));
        String token = service.issueAccess(tech());
        Thread.sleep(1200L);

        assertThatThrownBy(() -> service.parse(token, JwtService.TYP_ACCESS))
                .isInstanceOf(JwtException.class);
    }
}
