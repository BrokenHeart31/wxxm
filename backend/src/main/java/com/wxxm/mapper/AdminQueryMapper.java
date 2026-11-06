package com.wxxm.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 系统管理中心的读取/维护专用查询（`P6` 第一轮）。
 *
 * <p>为什么单独一个 Mapper：这里的查询是**管理视图**（带聚合、跨表计数），
 * 不属于任何业务域；放进 RbacMapper 会让"鉴权读取"与"管理检索"混在一起。
 *
 * <p>返回 `Map` 而不是新建 POJO：结果集字段随页面演进而变，
 * 为一个只读投影维护 3 个 POJO 的 getter/setter 不划算。字段名用**小写下划线**，
 * 调用方通过 `AdminRows` 统一取值（兼容 snake/camel 两种键），避免依赖 MyBatis 的键名策略。
 */
@Mapper
public interface AdminQueryMapper {

    /** 用户的角色（一次查完，避免逐行 N+1）。 */
    @Select("""
            <script>
            SELECT ur.user_id AS user_id, r.code AS role_code, r.name AS role_name
              FROM sys_user_role ur
              JOIN sys_role r ON r.id = ur.role_id
             WHERE ur.user_id IN
             <foreach item="id" collection="userIds" open="(" separator="," close=")">#{id}</foreach>
             ORDER BY r.id
            </script>
            """)
    List<Map<String, Object>> findUserRoles(@Param("userIds") List<Long> userIds);

    /** 角色列表 + 在用员工数 + 授权点数。 */
    @Select("""
            SELECT r.id            AS role_id,
                   r.code          AS role_code,
                   r.name          AS role_name,
                   r.status        AS role_status,
                   (SELECT COUNT(*) FROM sys_user u
                      JOIN sys_user_role ur2 ON ur2.user_id = u.id
                     WHERE ur2.role_id = r.id
                       AND u.deleted_at IS NULL
                       AND u.status = 1)                       AS staff_count,
                   (SELECT COUNT(*) FROM sys_role_menu rm
                     WHERE rm.role_id = r.id)                  AS perm_count
              FROM sys_role r
             ORDER BY r.id
            """)
    List<Map<String, Object>> findRoleStats();

    /** 角色的权限码（含权限点名称，用于矩阵展示）。 */
    @Select("""
            SELECT r.code AS role_code, m.perm_code AS perm_code, m.name AS perm_name
              FROM sys_role r
              JOIN sys_role_menu rm ON rm.role_id = r.id
              JOIN sys_menu m ON m.id = rm.menu_id
             WHERE m.perm_code IS NOT NULL
             ORDER BY r.id, m.perm_code
            """)
    List<Map<String, Object>> findRolePermissions();

    /** 角色可见的前端路由（sys_menu.path 非空的授权行）。 */
    @Select("""
            SELECT r.code AS role_code, m.path AS menu_path
              FROM sys_role r
              JOIN sys_role_menu rm ON rm.role_id = r.id
              JOIN sys_menu m ON m.id = rm.menu_id
             WHERE m.path IS NOT NULL AND m.path <> ''
             ORDER BY r.id, m.sort_no
            """)
    List<Map<String, Object>> findRoleMenus();

    /** 权限点目录（按模块前缀分组由服务层完成）。 */
    @Select("""
            SELECT m.perm_code AS perm_code, m.name AS perm_name, m.menu_type AS menu_type
              FROM sys_menu m
             WHERE m.perm_code IS NOT NULL
             ORDER BY m.perm_code
            """)
    List<Map<String, Object>> findPermissionCatalog();

    /** 网点 + 在用员工数。 */
    @Select("""
            SELECT b.id AS branch_id, b.code AS branch_code, b.name AS branch_name, b.status AS branch_status,
                   (SELECT COUNT(*) FROM sys_user u
                     WHERE u.branch_id = b.id AND u.deleted_at IS NULL AND u.status = 1) AS staff_count
              FROM branch b
             ORDER BY b.id
            """)
    List<Map<String, Object>> findBranchStats();

    /** 在用（未软删 + 启用）的管理员数量——"最后一个管理员"守卫的依据。 */
    @Select("""
            SELECT COUNT(DISTINCT u.id)
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
              JOIN sys_role r ON r.id = ur.role_id AND r.status = 1
             WHERE u.deleted_at IS NULL AND u.status = 1 AND r.code = 'ADMIN'
            """)
    int countActiveAdmins();

    /** 某账号是否持有指定角色码（用于"不能给自己加未授权角色"的判定）。 */
    @Select("""
            SELECT COUNT(*)
              FROM sys_user_role ur
              JOIN sys_role r ON r.id = ur.role_id
             WHERE ur.user_id = #{userId} AND r.code = #{roleCode}
            """)
    int countUserRole(@Param("userId") Long userId, @Param("roleCode") String roleCode);

    /** 角色码 -> id（校验角色存在且启用）。 */
    @Select("""
            SELECT id FROM sys_role
             WHERE code = #{code} AND status = 1
             LIMIT 1
            """)
    Long findEnabledRoleId(@Param("code") String code);

    /** 账号是否存在（含软删）——用户名唯一性检查用。 */
    @Select("""
            SELECT COUNT(*) FROM sys_user WHERE username = #{username} AND deleted_at IS NULL
            """)
    int countActiveUsername(@Param("username") String username);

    /** 某账号当前的角色 id（替换授权前先读，便于计算差异与守卫）。 */
    @Select("""
            SELECT ur.role_id FROM sys_user_role ur WHERE ur.user_id = #{userId} ORDER BY ur.role_id
            """)
    List<Long> findRoleIdsOfUser(@Param("userId") Long userId);

    /** 清空某账号的角色（随后重新插入，整体替换语义）。 */
    @org.apache.ibatis.annotations.Delete("""
            DELETE FROM sys_user_role WHERE user_id = #{userId}
            """)
    int deleteUserRoles(@Param("userId") Long userId);

    /** 授予一个角色。 */
    @org.apache.ibatis.annotations.Insert("""
            INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by)
            VALUES (#{userId}, #{roleId}, #{actor}, #{actor})
            """)
    int insertUserRole(@Param("userId") Long userId, @Param("roleId") Long roleId,
                       @Param("actor") String actor);

    // ---------------------------------------------------------------- 系统状态

    @Select("SELECT DATABASE()")
    String currentSchema();

    @Select("SELECT CURRENT_USER()")
    String currentDbUser();

    /** 已成功执行的最大迁移版本（字符串比较会错，按数值排）。 */
    @Select("""
            SELECT version FROM flyway_schema_history
             WHERE success = 1 AND version IS NOT NULL
             ORDER BY CAST(version AS UNSIGNED) DESC LIMIT 1
            """)
    String schemaVersion();

    @Select("""
            SELECT COUNT(*) FROM sys_user WHERE deleted_at IS NULL AND status = 1
            """)
    int countActiveUsers();

    @Select("""
            SELECT COUNT(*) FROM sys_user WHERE deleted_at IS NULL AND status = 0
            """)
    int countDisabledUsers();

    @Select("SELECT COUNT(*) FROM sys_role WHERE status = 1")
    int countRoles();

    @Select("SELECT COUNT(*) FROM branch WHERE status = 1")
    int countBranches();

    @Select("""
            SELECT COUNT(*) FROM sys_audit_log WHERE occurred_at >= CURRENT_DATE()
            """)
    long countAuditToday();

    @Select("""
            SELECT COUNT(*) FROM model_call_log
             WHERE created_at >= CURRENT_DATE()
               AND provider IS NOT NULL AND provider <> 'ollama'
            """)
    long countCloudCallsToday();

    @Select("SELECT COUNT(*) FROM assistant_conversation")
    long countConversations();

    /** 网点内员工的角色分布（网点页用）。 */
    @Select("""
            SELECT u.branch_id AS branch_id, r.code AS role_code, COUNT(*) AS staff_count
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
              JOIN sys_role r ON r.id = ur.role_id
             WHERE u.deleted_at IS NULL AND u.status = 1
             GROUP BY u.branch_id, r.code
            """)
    List<Map<String, Object>> findBranchRoleCounts();
}
