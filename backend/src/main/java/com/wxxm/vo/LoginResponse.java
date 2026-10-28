package com.wxxm.vo;

import java.util.List;

/** 登录响应（api-spec 第 2.1 节 login 第 10 项）：accessToken / refreshToken / expiresIn / user。 */
public record LoginResponse(String accessToken, String refreshToken, long expiresIn, LoginUser user) {

    /** user 段：roles 为角色码字符串数组，perms 为权限码数组（前端路由/按钮渲染来源之一）。 */
    public record LoginUser(Long id, String username, String realName, Long branchId,
                            List<String> roles, List<String> perms) {
    }
}
