package com.wxxm.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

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

    /** 在用（未软删 + 启用）的管理员数量——**只读用途**（概览/展示）。 */
    @Select("""
            SELECT COUNT(DISTINCT u.id)
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
              JOIN sys_role r ON r.id = ur.role_id AND r.status = 1
             WHERE u.deleted_at IS NULL AND u.status = 1 AND r.code = 'ADMIN'
            """)
    int countActiveAdmins();

    // ---------------------------------------------------------------- 最后管理员互斥（T-P620 / P0-1）

    /**
     * 取得"有效管理员数量"的**全局互斥锁**（`SELECT ... FOR UPDATE`）。
     *
     * <p>为什么锁 `sys_role` 的 ADMIN 行，而不是锁被操作的两个员工行：
     * <ul>
     *   <li>锁员工行只能串行化"操作同一个人"，两个管理员互停时锁的是**不同的行**，
     *       双方都能通过计数检查（这正是 P0-1 的成因）；</li>
     *   <li>`sys_role.code='ADMIN'` 是**稳定单行**（RBAC 基线由 V9 建立、不随业务变化），
     *       所有"会改变有效 ADMIN 数量"的事务都竞争同一行，天然串行；</li>
     *   <li>锁在 InnoDB 里、随事务提交自动释放，因此**多实例共享**，
     *       不依赖 JVM `synchronized` 或本地缓存。</li>
     * </ul>
     *
     * <p>加锁顺序约定（全仓唯一）：**先 ADMIN 角色行，再员工行**。任何新增的
     * "改管理员数量"的操作都必须遵守这个顺序，否则会引入死锁。
     *
     * @return ADMIN 角色 id；角色不存在时返回 {@code null}（调用方按 fail-loud 处理）
     */
    @Select("""
            SELECT id FROM sys_role WHERE code = 'ADMIN' FOR UPDATE
            """)
    Long lockAdminRoleRow();

    /**
     * 当前读（`FOR UPDATE`）取所有**在用管理员**的 id。
     *
     * <p>为什么不能用 {@link #countActiveAdmins()}：普通 `SELECT` 在 `REPEATABLE READ`
     * 下读的是事务开始时的**一致性快照**。事务里先查过员工（`requireUser`）就已经建立了快照，
     * 此时再 `COUNT(*)` 会返回加锁前的旧值——两个并发事务都读到 2，锁再正确也没用。
     * `FOR UPDATE` 是**当前读**，读最新已提交版本，并把读到的行锁住直到提交。
     *
     * <p>只取 id 不取 `COUNT(*)`：`SELECT COUNT(*) ... FOR UPDATE` 在 MySQL 里同样会锁扫描行，
     * 但返回聚合值无法在 Java 侧复核"锁到的到底是哪些人"；取 id 便于审计与断言。
     *
     * @return 在用管理员 id（升序，保证加锁顺序稳定）
     */
    @Select("""
            SELECT u.id
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
              JOIN sys_role r ON r.id = ur.role_id AND r.status = 1
             WHERE u.deleted_at IS NULL AND u.status = 1 AND r.code = 'ADMIN'
             ORDER BY u.id
             FOR UPDATE
            """)
    List<Long> lockActiveAdminIds();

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

    // ---------------------------------------------------------------- 员工行版本（T-P622 / P1-3）

    /**
     * 条件更新员工资料（`expectedVersion` 乐观并发）。
     *
     * <p>为什么用一条 `UPDATE ... WHERE row_version = ?` 而不是"先读后比对再写"：
     * 后者在两次读之间仍有窗口（正是 P1-3 的静默覆盖）。把版本比对放进 `WHERE`，
     * InnoDB 的行锁会让"比对 + 写"成为原子操作。
     *
     * @return 1 = 成功且版本 +1；0 = 版本已过期（或账号不存在/已删）
     */
    @Update("""
            UPDATE sys_user
               SET real_name = #{realName},
                   phone = #{phone},
                   branch_id = #{branchId},
                   row_version = row_version + 1,
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE id = #{userId} AND deleted_at IS NULL AND row_version = #{expectedVersion}
            """)
    int updateProfileIfVersionMatches(@Param("userId") Long userId,
                                      @Param("realName") String realName,
                                      @Param("phone") String phone,
                                      @Param("branchId") Long branchId,
                                      @Param("expectedVersion") long expectedVersion,
                                      @Param("actor") String actor);

    /**
     * 条件递增行版本（角色整体替换前调用；版本不匹配即放弃本次替换）。
     *
     * <p>角色存放在 `sys_user_role`（多行），无法用一条 UPDATE 完成 CAS；
     * 因此先用"账号行上的版本号"做一次条件推进：推进成功即表示本事务拿到了该账号的写权，
     * 之后再 `DELETE + INSERT` 角色行。失败则整笔回滚，不会出现"半套角色"。
     *
     * @return 1 = 成功；0 = 版本已过期
     */
    @Update("""
            UPDATE sys_user
               SET row_version = row_version + 1,
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE id = #{userId} AND deleted_at IS NULL AND row_version = #{expectedVersion}
            """)
    int bumpRowVersionIfMatches(@Param("userId") Long userId,
                                @Param("expectedVersion") long expectedVersion,
                                @Param("actor") String actor);

    /** 无条件递增行版本（启停/重置口令等"不需要用户提交版本"的管理动作）。 */
    @Update("""
            UPDATE sys_user
               SET row_version = row_version + 1
             WHERE id = #{userId}
            """)
    int bumpRowVersion(@Param("userId") Long userId);

    /** 当前行版本（409 响应体里给前端刷新用）。 */
    @Select("SELECT row_version FROM sys_user WHERE id = #{userId}")
    Long findRowVersion(@Param("userId") Long userId);

    /** 某账号当前的角色 id（替换授权前先读，便于计算差异与守卫）。 */
    @Select("""
            SELECT ur.role_id FROM sys_user_role ur WHERE ur.user_id = #{userId} ORDER BY ur.role_id
            """)
    List<Long> findRoleIdsOfUser(@Param("userId") Long userId);

    /** 清空某账号的角色（随后重新插入，整体替换语义）。 */
    @Delete("""
            DELETE FROM sys_user_role WHERE user_id = #{userId}
            """)
    int deleteUserRoles(@Param("userId") Long userId);

    /** 授予一个角色。 */
    @Insert("""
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

    // ---------------------------------------------------------------- 系统管理首页（ROUND-2 / 2.2）

    /** 今日新建工单数（按业务日）。 */
    @Select("SELECT COUNT(*) FROM repair_order WHERE created_at >= CURRENT_DATE()")
    long countOrdersToday();

    /** 当前网点今日新建工单数。 */
    @Select("""
            SELECT COUNT(*) FROM repair_order
             WHERE branch_id = #{branchId} AND created_at >= CURRENT_DATE()
            """)
    long countOrdersTodayOfBranch(@Param("branchId") Long branchId);

    /** 未结束工单数（状态不在 70/80）。 */
    @Select("SELECT COUNT(*) FROM repair_order WHERE status NOT IN (70, 80)")
    long countOpenOrders();

    /** 已阻塞且未结束的工单数（需要人处理）。 */
    @Select("""
            SELECT COUNT(*) FROM repair_order
             WHERE status NOT IN (70, 80)
               AND blocked_reason IS NOT NULL AND blocked_reason <> ''
            """)
    long countBlockedOrders();

    /** 各状态工单数（首页"需要关注"用真实分布，不编趋势）。 */
    @Select("""
            SELECT status AS status, COUNT(*) AS total
              FROM repair_order
             WHERE status NOT IN (70, 80)
             GROUP BY status
            """)
    List<Map<String, Object>> countOpenOrdersByStatus();

    /** 网点业务量：今日单量 + 未结束单量（按网点）。 */
    @Select("""
            SELECT b.name AS branch_name,
                   SUM(CASE WHEN o.created_at >= CURRENT_DATE() THEN 1 ELSE 0 END) AS today_orders,
                   SUM(CASE WHEN o.status NOT IN (70, 80) THEN 1 ELSE 0 END) AS open_orders
              FROM branch b
              LEFT JOIN repair_order o ON o.branch_id = b.id
             WHERE b.status = 1
             GROUP BY b.id, b.name
             ORDER BY today_orders DESC, open_orders DESC
            """)
    List<Map<String, Object>> findBranchLoad();

    /** 近期人员变更（只取账户类审计，按时间倒序）。 */
    @Select("""
            SELECT actor AS actor, action AS action, target AS target, occurred_at AS occurred_at
              FROM sys_audit_log
             WHERE action LIKE 'sys.user.%' OR action LIKE 'sys.role.assign%'
             ORDER BY occurred_at DESC
             LIMIT #{limit}
            """)
    List<Map<String, Object>> findRecentStaffChanges(@Param("limit") int limit);

    /** 待裁决保修结论的诊断数（S20 之后仍为 PENDING）。 */
    @Select("""
            SELECT COUNT(*) FROM repair_order
             WHERE status IN (20, 30) AND (warranty_status = 0 OR warranty_status IS NULL)
            """)
    long countPendingWarranty();

    @Select("""
            SELECT COUNT(*) FROM repair_order WHERE status = 50
            """)
    long countQcPending();

    @Select("""
            SELECT COUNT(*) FROM repair_order WHERE status = 60
            """)
    long countReadyToDeliver();

    /** 当前用户所属网点名称。 */
    @Select("SELECT name FROM branch WHERE id = #{branchId}")
    String findBranchName(@Param("branchId") Long branchId);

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

    // ---------------------------------------------------------------- 授权代次（T-P615）

    /**
     * 账号的授权事实：状态 + 用户代次 + 角色最大代次。
     *
     * <p>一次查询拿到"是否可用"与"代次"，避免每个请求打两条 SQL。
     * 停用角色（`r.status <> 1`）不参与 `MAX`：停用角色 = 授权整体失效，代次随之变化。
     */
    @Select("""
            SELECT u.id            AS id,
                   u.auth_version  AS auth_version,
                   u.status        AS status,
                   u.branch_id     AS branch_id,
                   u.deleted_at    AS deleted_at,
                   COALESCE(MAX(CASE WHEN r.status = 1 THEN r.auth_version END), 0) AS role_version
              FROM sys_user u
              LEFT JOIN sys_user_role ur ON ur.user_id = u.id
              LEFT JOIN sys_role r ON r.id = ur.role_id
             WHERE u.id = #{userId}
             GROUP BY u.id, u.auth_version, u.status, u.branch_id, u.deleted_at
            """)
    Map<String, Object> findAuthFacts(@Param("userId") Long userId);

    /** 用户代次 +1（角色/网点/口令/状态/强制下线）。 */
    @Update("""
            UPDATE sys_user
               SET auth_version = auth_version + 1,
                   updated_by = #{actor},
                   updated_at = CURRENT_TIMESTAMP(3)
             WHERE id = #{userId}
            """)
    int bumpUserAuthVersion(@Param("userId") Long userId, @Param("actor") String actor);

    /** 角色代次 +1（权限集变更）。 */
    @Update("""
            UPDATE sys_role
               SET auth_version = auth_version + 1,
                   updated_by = #{actor},
                   updated_at = CURRENT_TIMESTAMP(3)
             WHERE id = #{roleId}
            """)
    int bumpRoleAuthVersion(@Param("roleId") Long roleId, @Param("actor") String actor);

    /** 角色 id（含停用，用于守卫判定）。 */
    @Select("SELECT id FROM sys_role WHERE code = #{code} LIMIT 1")
    Long findRoleIdAnyStatus(@Param("code") String code);

    /** 角色的权限码（只读矩阵与差异预览的"当前值"）。 */
    @Select("""
            SELECT m.perm_code
              FROM sys_role_menu rm
              JOIN sys_menu m ON m.id = rm.menu_id
             WHERE rm.role_id = #{roleId} AND m.perm_code IS NOT NULL
             ORDER BY m.perm_code
            """)
    List<String> findPermCodesOfRole(@Param("roleId") Long roleId);

    /** 权限码 -> 菜单 id（只取权限行，不碰目录行）。 */
    @Select("""
            <script>
            SELECT id AS menu_id, perm_code
              FROM sys_menu
             WHERE perm_code IN
             <foreach item="code" collection="codes" open="(" separator="," close=")">#{code}</foreach>
            </script>
            """)
    List<Map<String, Object>> findMenusByPermCodes(@Param("codes") List<String> codes);

    /**
     * 清空角色的**权限行**授权。
     *
     * <p>刻意只删 `perm_code IS NOT NULL` 的行：目录行（如"系统管理"）没有权限码，
     * 它是否存在只影响菜单树渲染，不属于"授权集合"语义；一刀切删干净会把目录也删掉。
     */
    @Delete("""
            DELETE FROM sys_role_menu
             WHERE role_id = #{roleId}
               AND menu_id IN (SELECT id FROM sys_menu WHERE perm_code IS NOT NULL)
            """)
    int deleteRolePerms(@Param("roleId") Long roleId);

    /** 授予一个权限行。 */
    @Insert("""
            INSERT INTO sys_role_menu (role_id, menu_id, created_by, updated_by)
            VALUES (#{roleId}, #{menuId}, #{actor}, #{actor})
            """)
    int insertRolePerm(@Param("roleId") Long roleId, @Param("menuId") Long menuId,
                       @Param("actor") String actor);

    /** 持有该角色的人数（未软删；用于"影响面"提示）。 */
    @Select("""
            SELECT COUNT(DISTINCT u.id)
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
             WHERE ur.role_id = #{roleId} AND u.deleted_at IS NULL
            """)
    int countUsersWithRole(@Param("roleId") Long roleId);

    /** 持有该角色且**在用**的人数（会被立即踢下线的人）。 */
    @Select("""
            SELECT COUNT(DISTINCT u.id)
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
             WHERE ur.role_id = #{roleId} AND u.deleted_at IS NULL AND u.status = 1
            """)
    int countActiveUsersWithRole(@Param("roleId") Long roleId);

    /** 角色当前代次（并发保护）。 */
    @Select("SELECT auth_version FROM sys_role WHERE id = #{roleId}")
    Integer findRoleAuthVersion(@Param("roleId") Long roleId);

    // ---------------------------------------------------------------- 网点生命周期（T-P616）

    /** 该网点未结束的工单数（70 交付 / 80 取消 视为结束）。 */
    @Select("""
            SELECT COUNT(*) FROM repair_order WHERE branch_id = #{branchId} AND status NOT IN (70,80)
            """)
    int countPendingOrdersByBranch(@Param("branchId") Long branchId);

    /** 该网点历史工单总数（停用提示用，不阻断）。 */
    @Select("SELECT COUNT(*) FROM repair_order WHERE branch_id = #{branchId}")
    int countOrdersByBranch(@Param("branchId") Long branchId);

    /** 该网点在用员工数（停用前必须为 0，否则员工会失去数据范围归属）。 */
    @Select("""
            SELECT COUNT(*) FROM sys_user
             WHERE branch_id = #{branchId} AND deleted_at IS NULL AND status = 1
            """)
    int countActiveStaffByBranch(@Param("branchId") Long branchId);

    /** 网点编码是否已被占用（含停用网点：编码不可复用）。 */
    @Select("SELECT COUNT(*) FROM branch WHERE code = #{code}")
    int countBranchCode(@Param("code") String code);

    /** 启用中的网点数（"最后一个网点"守卫）。 */
    @Select("SELECT COUNT(*) FROM branch WHERE status = 1")
    int countEnabledBranches();
}
