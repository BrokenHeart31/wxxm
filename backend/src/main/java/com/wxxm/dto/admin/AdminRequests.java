package com.wxxm.dto.admin;

import java.util.List;

/**
 * 系统管理写请求（`P6` 第一轮）。
 *
 * <p>字段刻意"少而窄"：**不可授权的系统字段**（id / username / status / passwordHash /
 * createdBy / updatedBy）不出现在编辑请求里——想改必须走各自专用端点（状态、角色、重置口令），
 * 这样每个高危动作都有自己的权限判定与审计动作码。
 */
public final class AdminRequests {

    private AdminRequests() {
    }

    /** 新建员工账号。 */
    public record UserCreate(
            String username,
            String realName,
            String phone,
            Long branchId,
            List<String> roleCodes,
            String password) {
    }

    /** 编辑基本资料（**不含**用户名/状态/角色/口令）。 */
    public record UserUpdate(String realName, String phone, Long branchId) {
    }

    /** 启用 / 停用。 */
    public record UserStatus(boolean enabled) {
    }

    /** 整体替换角色集合（不是增量）。 */
    public record UserRoles(List<String> roleCodes) {
    }

    /** 重置口令（管理员设定新口令；不回显、不落日志）。 */
    public record PasswordReset(String newPassword) {
    }
}
