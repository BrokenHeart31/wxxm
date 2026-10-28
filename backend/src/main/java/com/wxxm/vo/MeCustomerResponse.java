package com.wxxm.vo;

import java.util.List;

/**
 * /auth/me 的 CUSTOMER 主体响应。
 *
 * <p>CUSTOMER 是**主体类型**，不是 RBAC 角色（api-spec 第 2 节 / ADR-0044 排除项）：
 * perms 恒为三个 *:self 中的两个只读/建单 scope，绝不包含任何员工权限码。
 */
public record MeCustomerResponse(String ptype, Long customerId, String name, String phoneMasked,
                                 List<String> perms) {
}
