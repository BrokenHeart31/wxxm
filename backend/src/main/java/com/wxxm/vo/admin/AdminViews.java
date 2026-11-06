package com.wxxm.vo.admin;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 系统管理中心的读模型集合（`P6` 第一轮）。
 *
 * <p>集中在一个文件里，是因为它们同属"管理视角"的投影：**不是**业务实体，
 * 字段随管理页面演进；分散成十几个文件只会增加导航成本。
 * 每个 record 都是**只读**投影，写操作一律走 DTO。
 */
public final class AdminViews {

    private AdminViews() {
    }

    /**
     * 员工账户视图（列表与详情共用）。
     *
     * @param phoneMasked 手机号脱敏（列表页不需要完整号码；完整值不对外返回）
     * @param roles       角色码（稳定顺序，按 sys_role.id）
     * @param self        是否为当前登录账号（前端据此隐藏"停用/改角色"等自伤操作）
     */
    public record UserView(
            Long id,
            String username,
            String realName,
            String phoneMasked,
            Long branchId,
            String branchName,
            Integer status,
            String statusLabel,
            List<String> roles,
            List<String> roleNames,
            LocalDateTime lastLoginAt,
            String lastLoginIp,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            boolean self) {
    }

    /**
     * 角色视图（4.2）。
     *
     * @param staffCount 在用员工数（未软删且启用）
     * @param permCount  已授权限点数
     * @param permissions 权限码（只读矩阵用；本轮不提供在线改授权，见 ADR-0080）
     * @param menus       该角色可见的前端路由（由 sys_menu.path 派生）
     */
    public record RoleView(
            String code,
            String name,
            Integer status,
            int staffCount,
            int permCount,
            List<String> permissions,
            List<String> menus) {
    }

    /** 网点视图（4.4）：人数 + 各角色人数。 */
    public record BranchView(
            Long id,
            String code,
            String name,
            Integer status,
            int staffCount,
            Map<String, Integer> roleCounts) {
    }

    /** 权限点目录（按模块前缀分组，供矩阵表头使用）。 */
    public record PermissionGroup(String module, List<PermissionItem> items) {
    }

    /** 单个权限点。 */
    public record PermissionItem(String code, String name) {
    }

    /** 审计条目（4.5）。detail 已脱敏（不含口令/Token/密钥）。 */
    public record AuditView(
            Long id,
            LocalDateTime occurredAt,
            String actor,
            String actorRoles,
            String action,
            String targetType,
            String targetId,
            Long branchId,
            String result,
            String traceId,
            String ip,
            Map<String, Object> detail) {
    }

    /** 系统概览（只用真实计数，不造 KPI）。 */
    public record Overview(
            int usersTotal,
            int usersActive,
            int usersDisabled,
            int roles,
            int branches,
            long auditToday,
            long cloudCallsToday,
            long assistantConversations) {
    }

    /** 运行状态（8：数据与存储、AI 与模型）。 */
    public record Runtime(
            String dbSchema,
            String dbUser,
            String schemaVersion,
            String storageProvider,
            String storageRoot,
            boolean storageWritable,
            String scanProvider,
            String embeddingProvider,
            String embeddingModel,
            int embeddingDimension,
            String chatProvider,
            String chatModel,
            boolean cloudConfigured,
            boolean cloudEnabled,
            String routingMode,
            boolean allowCloudFallback) {
    }

    /**
     * 单条系统配置的展示项。
     *
     * @param state           READY / MISSING / WARNING / INFO
     * @param sensitive       true 表示"只显示是否就绪"，永不返回真实值
     * @param restartRequired 是否需重启才生效（页面必须明示，不能让管理员误以为即时生效）
     */
    public record ConfigItem(
            String key,
            String label,
            String value,
            String state,
            boolean sensitive,
            boolean restartRequired,
            String note) {
    }

    /** 系统配置页（6.5）：运行状态 + 配置项 + 明示"哪些改了要重启"。 */
    public record SystemView(Runtime runtime, List<ConfigItem> config, List<String> notices) {
    }
}
