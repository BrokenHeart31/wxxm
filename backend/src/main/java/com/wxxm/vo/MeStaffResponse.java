package com.wxxm.vo;

import java.util.List;

/** /auth/me 的 STAFF 主体响应（perms 每次实时查库，api-spec 第 2.1 节 me 第 5 项）。 */
public record MeStaffResponse(String ptype, Long id, String username, String realName, Long branchId,
                              List<RoleItem> roles, List<String> perms) {
}
