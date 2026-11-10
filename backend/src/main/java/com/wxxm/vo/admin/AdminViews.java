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
            boolean self,
            /** 行版本（V18）：编辑/改角色时作为 `expectedVersion` 回传，用于并发冲突检测。 */
            long version) {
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

    /** 网点视图（4.4）：人数 + 各角色人数 + 生命周期前置检查所需计数。 */
    public record BranchView(
            Long id,
            String code,
            String name,
            Integer status,
            int staffCount,
            Map<String, Integer> roleCounts,
            /** 未结束工单数（状态不在 70/80）；停用前必须为 0。 */
            int pendingOrders,
            /** 历史工单总数（停用不阻断，但页面要如实展示"这家网点干过多少活"）。 */
            int totalOrders) {
    }

    /**
     * 角色授权变更预览（`T-P615` / 4.3）。
     *
     * <p>差异由服务端计算：前端只提交"目标集合"，**不提交差异**——否则客户端可以
     * 只显示一个无害的 diff 而实际提交另一份权限集。
     *
     * @param currentVersion 当前角色代次（提交时必须带回）
     * @param affectedUsers  持有该角色且在用的人数（这些人会被强制重新登录）
     * @param warnings       高危提示（如"该角色将失去全部管理能力"）
     */
    public record RolePermissionPreview(
            String roleCode,
            String roleName,
            int currentVersion,
            List<String> current,
            List<String> next,
            List<String> added,
            List<String> removed,
            int affectedUsers,
            List<String> warnings) {
    }

    /** 角色授权变更结果。 */
    public record RolePermissionResult(
            String roleCode,
            int version,
            List<String> added,
            List<String> removed,
            int affectedUsers,
            String message) {
    }

    /**
     * 运行期配置项（`T-P616`）。
     *
     * @param source       DB / ENV：当前生效值来自哪里（DB 覆盖 ENV，页面必须显式标注）
     * @param enumValues   ENUM 的闭集（其它类型为空）
     * @param editable     是否允许在线编辑（本表只放可即时生效的项，恒为 true；
     *                     保留该字段是为了将来出现"只读的 DB 行"时不用改契约）
     */
    public record ConfigView(
            String key,
            String group,
            String label,
            String description,
            String valueType,
            String value,
            String defaultValue,
            List<String> enumValues,
            Long minValue,
            Long maxValue,
            int version,
            boolean restartRequired,
            /** 生效来源：`ENV`（部署配置，尚未被配置中心接管）/ `DB`（管理员已接管）/ `DEFAULT`。 */
            String source,
            String updatedBy,
            LocalDateTime updatedAt,
            boolean editable,
            /** 部署配置里该键的值（用于解释"环境变量被 DB 覆盖"）；无部署配置时为 null。 */
            String deploymentValue,
            /** 部署值与当前生效值是否不同（页面据此提示"配置中心已接管"）。 */
            boolean deploymentDiffers) {
    }

    /** 配置变更历史条目（只追加）。 */
    public record ConfigHistoryView(
            Long id,
            String configKey,
            String action,
            String oldValue,
            String newValue,
            Integer oldVersion,
            Integer newVersion,
            String changedBy,
            LocalDateTime changedAt,
            String reason) {
    }

    /** 配置页载荷：可编辑项 + 只读项（环境变量托管）+ 提示。 */
    public record ConfigPage(
            List<ConfigView> items,
            List<ConfigItem> readOnly,
            List<String> notices) {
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

    // ================================================================ 系统管理首页（ROUND-2 / 2.2）

    /**
     * 系统管理首页。
     *
     * <p>三段式：核心状态 / 业务管理概况 / 系统健康。**只放能指导动作的信息**：
     * 每个数字都能点进对应页面，每条健康状态都能说清"正常还是异常、去哪里处理"。
     *
     * @param core   核心状态（4 项，不再多）
     * @param manage 待处理事项与近期变化（按真实计数生成，无数据时为空数组）
     * @param health 系统健康（数据库 / 存储 / 本地 AI / 云端 AI / 知识库）
     */
    public record Home(Core core, List<ManageItem> manage, List<HealthItem> health) {
    }

    /**
     * 核心状态。
     *
     * @param staffActive 在册启用员工数
     * @param branchName  当前账号所属网点（无归属时为空）
     * @param ordersToday 本网点今日新建工单
     * @param exceptions  已阻塞且未结束的工单（真正需要人处理的）
     */
    public record Core(int staffActive, String branchName, long ordersToday, long exceptions) {
    }

    /**
     * 一条管理事项。
     *
     * @param title       事项名（用户可读）
     * @param detail      一句话现状（含真实数字）
     * @param tone        `info` / `warning` / `danger` / `neutral`
     * @param route       点进去的页面（前端路由）；空表示不可点
     * @param actionLabel 按钮文案；空表示不显示按钮
     */
    public record ManageItem(String title, String detail, String tone, String route, String actionLabel) {
    }

    /**
     * 一条健康状态。
     *
     * @param key         `db` / `storage` / `ai-local` / `ai-cloud` / `kb`
     * @param label       显示名
     * @param status      `ONLINE` / `OFFLINE` / `UNCONFIGURED` / `DISABLED`
     * @param statusLabel 中文状态（在线 / 异常 / 未配置 / 已停用）
     * @param detail      一句说明（不说内部地址与密钥）
     * @param route       去哪里配置
     */
    public record HealthItem(String key, String label, String status, String statusLabel, String detail,
                             String route) {
    }
}
