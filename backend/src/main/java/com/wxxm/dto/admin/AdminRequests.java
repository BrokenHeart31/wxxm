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

    /**
     * 编辑基本资料（**不含**用户名/状态/角色/口令）。
     *
     * @param expectedVersion 读取时拿到的 `row_version`；与库内不一致 → 409（有人先改了）
     */
    public record UserUpdate(String realName, String phone, Long branchId, Long expectedVersion) {
    }

    /** 启用 / 停用。 */
    public record UserStatus(boolean enabled) {
    }

    /**
     * 整体替换角色集合（不是增量）。
     *
     * @param expectedVersion 读取时拿到的 `row_version`；与库内不一致 → 409
     */
    public record UserRoles(List<String> roleCodes, Long expectedVersion) {
    }

    /** 重置口令（管理员设定新口令；不回显、不落日志）。 */
    public record PasswordReset(String newPassword) {
    }

    /**
     * 在线修改角色授权（`T-P615` / 4.3）。
     *
     * @param permCodes       目标权限码集合（**整体替换**，不是增量）
     * @param expectedVersion 预览时拿到的角色代次；与库内不一致 → 409（有人先改了）
     * @param reason          变更原因（写审计；高危动作不能"无名修改"）
     */
    public record RolePermissions(List<String> permCodes, Integer expectedVersion, String reason) {
    }

    /** 新建网点（编码一经分配不可修改、不可复用）。 */
    public record BranchCreate(String code, String name) {
    }

    /** 编辑网点（只允许改名；编码与 id 不在 DTO 里）。 */
    public record BranchUpdate(String name) {
    }

    /** 启停网点。停用必须说明原因（写审计）。 */
    public record BranchStatus(boolean enabled, String reason) {
    }

    /** 修改运行期配置。 */
    public record ConfigUpdate(String value, Integer expectedVersion, String reason) {
    }

    /** 回滚配置到某个历史版本。 */
    public record ConfigRollback(Integer targetVersion, String reason) {
    }
}
