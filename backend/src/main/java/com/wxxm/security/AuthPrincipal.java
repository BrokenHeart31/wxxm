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
 * @param authVersion 签发时的授权代次（`u{userVer}r{roleVer}`）；员工必须具备
 * @param sid 员工登录会话标识；旧员工令牌缺失时重新登录
 */
public record AuthPrincipal(
        String ptype,
        Long id,
        String username,
        String realName,
        Long branchId,
        List<String> roles,
        Set<String> perms,
        String jti,
        String authVersion,
        String sid) {

    /**
     * 兼容构造器：不携带授权代次。
     *
     * <p>保留它是为了让"不关心代次"的调用点（单测、内部工具、纯函数投影）不必改写；
     * **真实员工登录必须同时签入授权代次与 sid**。
     */
    public AuthPrincipal(String ptype, Long id, String username, String realName, Long branchId,
                         List<String> roles, Set<String> perms, String jti) {
        this(ptype, id, username, realName, branchId, roles, perms, jti, null, null);
    }

    public AuthPrincipal(String ptype, Long id, String username, String realName, Long branchId,
                         List<String> roles, Set<String> perms, String jti, String authVersion) {
        this(ptype, id, username, realName, branchId, roles, perms, jti, authVersion, null);
    }

    public static final String PTYPE_STAFF = "STAFF";
    public static final String PTYPE_CUSTOMER = "CUSTOMER";

    public boolean isStaff() {
        return PTYPE_STAFF.equals(ptype);
    }
}
