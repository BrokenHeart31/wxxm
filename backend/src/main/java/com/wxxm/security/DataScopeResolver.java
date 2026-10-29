package com.wxxm.security;

import com.wxxm.common.exception.UnauthorizedException;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 从已认证主体推导 {@link DataScope}（T-P107）。
 *
 * <p>纯函数式组件：无状态、不查库、不读请求参数。规则写死在这里，避免每个端点各写一份口径。
 * 角色码取自令牌 claims（`ADR-0048` 无状态口径），因此"角色变更"最坏 30 分钟生效；
 * 权限点则走 {@code /auth/me} 的实时查库路径。
 */
@Component
public class DataScopeResolver {

    /**
     * 推导数据范围。
     *
     * @param principal 已认证主体（来自令牌，不由客户端字段构造）
     * @return 该主体的数据范围
     * @throws UnauthorizedException 主体为空（理论上过滤器链已拦截，这里兜底）
     */
    public DataScope from(AuthPrincipal principal) {
        if (principal == null) {
            throw new UnauthorizedException();
        }
        List<String> roles = principal.roles() == null ? List.of() : principal.roles();
        if (!principal.isStaff()) {
            // CUSTOMER 是主体类型而非 RBAC 角色：不参与网点范围，也没有跨网点能力
            return new DataScope(principal.ptype(), principal.id(), null, null, false, roles);
        }
        boolean branchWide = roles.contains(DataScope.ROLE_ADMIN) || roles.contains(DataScope.ROLE_MGR);
        return new DataScope(principal.ptype(), principal.id(), principal.username(), principal.branchId(),
                branchWide, roles);
    }
}
