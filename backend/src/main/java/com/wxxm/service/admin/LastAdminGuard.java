package com.wxxm.service.admin;

import com.wxxm.common.exception.BadRequestException;
import com.wxxm.mapper.AdminQueryMapper;

import java.util.List;

/**
 * 「至少保留一名有效管理员」的**数据库级互斥**（`T-P620` / `P0-1`）。
 *
 * <p><b>为什么必须是数据库锁，而不是 Java 锁</b>：
 * 应用可以多实例部署（`T-P615` 已按多实例验收），`synchronized`、`ReentrantLock`、
 * 本地缓存都只在一个 JVM 内生效；两个实例各自读到"还有 2 个管理员"后各停用一人，
 * 系统就会归零。唯一跨实例的互斥点是**同一张表里同一行的行锁**。
 *
 * <p><b>锁对象的选择</b>：`sys_role` 中 `code='ADMIN'` 的那一行。
 * <ul>
 *   <li>它是**稳定单行**：由 `V9__rbac_reconcile.sql` 建立，业务运行期不会增删；</li>
 *   <li>它**与具体员工无关**：锁员工行只能串行化"操作同一个人"，
 *       而 P0 的成因恰恰是两个管理员操作**不同的人**；</li>
 *   <li>它**语义正当**：本不变量保护的就是"ADMIN 这个角色必须至少有一个在用持有者"。</li>
 * </ul>
 *
 * <p><b>当前读（current read）是必需的</b>：`REPEATABLE READ` 下普通 `SELECT` 读事务快照。
 * 事务在加锁前通常已经查过目标员工（`requireUser`），快照已经建立；此时 `COUNT(*)`
 * 会返回加锁前的旧值，加锁就白加了。因此计数必须用 `FOR UPDATE` 走当前读。
 *
 * <p><b>加锁顺序（全仓唯一约定）</b>：先 `sys_role(ADMIN)` 行，再 `sys_user` 行。
 * 任何会改变"有效 ADMIN 数量"的新操作都必须复用本类，否则会绕过不变量或引入死锁。
 *
 * <p>本类**不做事务管理**：必须在调用方已经开启的事务里使用，否则锁在方法返回时即释放，
 * 保护范围退化为"计数那一瞬间"。
 */
public final class LastAdminGuard {

    private final AdminQueryMapper query;

    public LastAdminGuard(AdminQueryMapper query) {
        this.query = query;
    }

    /**
     * 取得全局互斥锁，并返回**当前读**下的有效管理员 id。
     *
     * @return 在用管理员 id（升序）
     * @throws IllegalStateException ADMIN 角色行缺失（基线被破坏，必须 fail-loud）
     */
    public List<Long> lockAndLoadActiveAdminIds() {
        Long roleId = query.lockAdminRoleRow();
        if (roleId == null) {
            // RBAC 基线缺失不是"业务前置不满足"，而是部署/迁移被破坏；
            // 绝不能降级成"没有管理员所以允许操作"。
            throw new IllegalStateException("ADMIN 角色缺失：RBAC 基线不完整，拒绝执行管理员变更");
        }
        return query.lockActiveAdminIds();
    }

    /**
     * 停用/降级前的断言：操作后有效管理员数量不得为 0。
     *
     * @param activeAdminIds 当前读得到的在用管理员 id
     * @param targetUserId   本次被停用/降级的账号
     * @param message        违例提示（由调用方给出具体语境）
     * @throws BadRequestException 目标是最后一名有效管理员
     */
    public void requireAnotherAdminRemains(List<Long> activeAdminIds, Long targetUserId, String message) {
        long remaining = activeAdminIds.stream().filter(id -> !id.equals(targetUserId)).count();
        if (remaining < 1) {
            throw new BadRequestException(message);
        }
    }
}
