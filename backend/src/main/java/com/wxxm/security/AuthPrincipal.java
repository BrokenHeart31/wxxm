package com.wxxm.security;

import java.util.List;
import java.util.Set;

/**
 * 已认证主体（来自令牌，**不由客户端字段构造**）。
 *
 * @param ptype    STAFF / CUSTOMER（api-spec 第 2 节：CUSTOMER 是主体类型，不是 RBAC 角色）
 * @param id       STAFF 为 sys_user.id；CUSTOMER 为 customer.id
 * @param username 仅 STAFF 有
 * @param realName 仅 STAFF 有
 * @param branchId 仅 STAFF 有
 * @param roles    角色码（仅 STAFF；CUSTOMER 恒为空）
 * @param perms    权限码集合（进令牌 claims，供方法级鉴权快路径使用）
 * @param jti      令牌唯一标识（审计用）
 */
public record AuthPrincipal(
        String ptype,
        Long id,
        String username,
        String realName,
        Long branchId,
        List<String> roles,
        Set<String> perms,
        String jti) {

    public static final String PTYPE_STAFF = "STAFF";
    public static final String PTYPE_CUSTOMER = "CUSTOMER";

    public boolean isStaff() {
        return PTYPE_STAFF.equals(ptype);
    }
}
