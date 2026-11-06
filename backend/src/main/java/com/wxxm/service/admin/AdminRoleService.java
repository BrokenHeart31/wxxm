package com.wxxm.service.admin;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.dto.admin.AdminRequests;
import com.wxxm.mapper.AdminQueryMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.account.AccountStatusChecker;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 角色与权限（`P6` 一轮只读；二轮 `T-P615` 增加在线改授权）。
 *
 * <p><b>为什么改授权必须连带"令牌失效"</b>：JWT 里的 `perms` 是签发那一刻的快照，
 * 最长 30 分钟不变。只改 `sys_role_menu` 而不换代次，会出现"页面显示权限已收回，
 * 对方仍能操作"的假象——这是比"不能改"更危险的状态。因此本类每次改写都在**同一事务**里
 * `sys_role.auth_version + 1`，由 `AccountStatusChecker` 在下一次请求比对（≤3s）。
 *
 * <p><b>五条守卫</b>（每条都有对应测试）：
 * <ol>
 *   <li>不能编辑**自己持有**的角色 —— 否则管理员可以给自己的角色加权限，等于自我提权；</li>
 *   <li>ADMIN 角色必须保留 4 个系统写权限（`sys:user:write`、`sys:role:write`、
 *       `sys:branch:write`、`sys:config:write`）—— 删掉就再也没人能管理权限；</li>
 *   <li>只有 ADMIN 能持有 `sys:*` 权限（高危系统权限不得分配给普通岗位）；</li>
 *   <li>未知权限码 → 400（不接受"写进去等以后再实现"）；</li>
 *   <li>`expectedVersion` 不符 → 409（两人同时编辑时，后提交者必须重新预览）。</li>
 * </ol>
 */
@Service
public class AdminRoleService {

    /** ADMIN 角色不得丢失的权限（少了任何一个都会让系统失去可管理性）。 */
    private static final Set<String> ADMIN_REQUIRED = Set.of(
            "sys:user:write", "sys:role:write", "sys:branch:write", "sys:config:write");

    private final AdminQueryMapper query;
    private final AuditRecorder audit;
    private final AccountStatusChecker statusChecker;

    public AdminRoleService(AdminQueryMapper query, AuditRecorder audit, AccountStatusChecker statusChecker) {
        this.query = query;
        this.audit = audit;
        this.statusChecker = statusChecker;
    }

    /** 全部角色 + 权限 + 菜单 + 人数。 */
    public List<AdminViews.RoleView> roles() {
        Map<String, List<String>> perms = new LinkedHashMap<>();
        for (Map<String, Object> row : query.findRolePermissions()) {
            String code = AdminUserService.str(row, "role_code", "roleCode");
            String perm = AdminUserService.str(row, "perm_code", "permCode");
            if (code != null && perm != null) {
                perms.computeIfAbsent(code, k -> new ArrayList<>()).add(perm);
            }
        }
        Map<String, List<String>> menus = new LinkedHashMap<>();
        for (Map<String, Object> row : query.findRoleMenus()) {
            String code = AdminUserService.str(row, "role_code", "roleCode");
            String path = AdminUserService.str(row, "menu_path", "menuPath");
            if (code != null && path != null) {
                menus.computeIfAbsent(code, k -> new ArrayList<>()).add(path);
            }
        }
        List<AdminViews.RoleView> out = new ArrayList<>();
        for (Map<String, Object> row : query.findRoleStats()) {
            String code = AdminUserService.str(row, "role_code", "roleCode");
            out.add(new AdminViews.RoleView(
                    code,
                    AdminUserService.str(row, "role_name", "roleName"),
                    AdminUserService.intOf(row, "role_status", "roleStatus"),
                    AdminUserService.intOf(row, "staff_count", "staffCount"),
                    AdminUserService.intOf(row, "perm_count", "permCount"),
                    List.copyOf(perms.getOrDefault(code, List.of())),
                    List.copyOf(menus.getOrDefault(code, List.of()))));
        }
        return out;
    }

    /**
     * 权限点目录（按模块前缀分组）。
     *
     * <p>分组用权限码前缀而不是菜单树：矩阵表的表头需要稳定的"业务域"维度，
     * 菜单树会随页面调整而变化。
     */
    public List<AdminViews.PermissionGroup> catalog() {
        Map<String, List<AdminViews.PermissionItem>> groups = new LinkedHashMap<>();
        for (Map<String, Object> row : query.findPermissionCatalog()) {
            String code = AdminUserService.str(row, "perm_code", "permCode");
            if (code == null) {
                continue;
            }
            String module = code.contains(":") ? code.substring(0, code.indexOf(':')) : "other";
            groups.computeIfAbsent(module.toUpperCase(Locale.ROOT), k -> new ArrayList<>())
                    .add(new AdminViews.PermissionItem(code, AdminUserService.str(row, "perm_name", "permName")));
        }
        List<AdminViews.PermissionGroup> out = new ArrayList<>();
        groups.forEach((module, items) -> out.add(new AdminViews.PermissionGroup(module, List.copyOf(items))));
        return out;
    }

    /**
     * 预览一次授权变更（不改库）。
     *
     * @param roleCode 角色码
     * @param permCodes 目标权限码集合；`null` = 只读预览（next 等于 current）
     * @param me       当前管理员（用于自我提权守卫）
     */
    public AdminViews.RolePermissionPreview preview(String roleCode, List<String> permCodes, AuthPrincipal me) {
        RoleRef role = requireRole(roleCode);
        requireNotSelf(roleCode, me);
        List<String> current = query.findPermCodesOfRole(role.id());
        Set<String> next = normalize(permCodes == null ? current : permCodes);
        validate(roleCode, next);
        List<String> added = new ArrayList<>(new TreeSet<>(next));
        added.removeAll(current);
        List<String> removed = new ArrayList<>(current);
        removed.removeAll(next);
        List<String> warnings = new ArrayList<>();
        if ("ADMIN".equals(roleCode) && !next.containsAll(ADMIN_REQUIRED)) {
            warnings.add("ADMIN 角色缺少系统写权限，提交会被拒绝（系统将失去可管理性）。");
        }
        if ("ADMIN".equals(roleCode) && removed.contains("sys:role:read")) {
            warnings.add("移除 sys:role:read 后，管理员将看不到角色页面；请确认这是有意为之。");
        }
        if (next.isEmpty()) {
            warnings.add("目标权限集为空：该角色的成员登录后将看不到任何业务入口。");
        }
        int affected = query.countActiveUsersWithRole(role.id());
        if (affected > 0) {
            warnings.add("提交后 " + affected + " 名在用成员会被强制重新登录（≤3 秒生效）。");
        }
        return new AdminViews.RolePermissionPreview(role.code(), role.name(), role.version(),
                List.copyOf(current), List.copyOf(new TreeSet<>(next)), added, removed, affected, warnings);
    }

    /**
     * 提交授权变更。
     *
     * <p>整体替换语义：先删该角色的权限行，再插入目标集合；与代次 +1 同事务。
     * 提交后本进程立即清空账号状态缓存（`invalidateAll`），其它实例 ≤3s 收敛。
     */
    @Transactional
    public AdminViews.RolePermissionResult update(String roleCode, AdminRequests.RolePermissions req,
                                                  AuthPrincipal me) {
        if (req == null || req.permCodes() == null) {
            throw new BadRequestException("permCodes 必填（整体替换；清空请显式传空数组）");
        }
        String reason = req.reason() == null ? "" : req.reason().trim();
        if (reason.length() < 2 || reason.length() > 200) {
            throw new BadRequestException("变更原因需为 2~200 字（高危动作必须留痕）");
        }
        RoleRef role = requireRole(roleCode);
        requireNotSelf(roleCode, me);
        if (req.expectedVersion() == null) {
            throw new BadRequestException("expectedVersion 必填（先预览再提交）");
        }
        if (!req.expectedVersion().equals(role.version())) {
            throw new ConflictException("角色授权已被其他管理员修改，请重新预览后提交",
                    Map.of("currentVersion", role.version()));
        }
        List<String> current = query.findPermCodesOfRole(role.id());
        Set<String> next = normalize(req.permCodes());
        validate(roleCode, next);

        List<Map<String, Object>> menus = next.isEmpty() ? List.of() : query.findMenusByPermCodes(List.copyOf(next));
        if (menus.size() != next.size()) {
            throw new BadRequestException("存在无法解析的权限码（菜单表中找不到）");
        }
        int before = query.deleteRolePerms(role.id());
        String actor = AuditActor.current();
        for (Map<String, Object> menu : menus) {
            Long menuId = AdminUserService.longOf(menu, "menu_id", "menuId");
            if (menuId == null) {
                throw new IllegalStateException("菜单 id 解析失败");
            }
            query.insertRolePerm(role.id(), menuId, actor);
        }
        query.bumpRoleAuthVersion(role.id(), actor);
        statusChecker.invalidateAll();

        List<String> added = new ArrayList<>(new TreeSet<>(next));
        added.removeAll(current);
        List<String> removed = new ArrayList<>(current);
        removed.removeAll(next);
        int affected = query.countActiveUsersWithRole(role.id());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("added", added);
        detail.put("removed", removed);
        detail.put("affectedUsers", affected);
        detail.put("reason", reason);
        detail.put("deletedRows", before);
        audit.record(new AuditEvent(actor, "sys.role.permissions", roleCode, detail));
        return new AdminViews.RolePermissionResult(roleCode, role.version() + 1, added, removed, affected,
                "已保存；" + affected + " 名在用成员将在 3 秒内需要重新登录");
    }

    // ------------------------------------------------------------------ 内部

    private void requireNotSelf(String roleCode, AuthPrincipal me) {
        if (me == null || me.id() == null) {
            return;
        }
        if (query.countUserRole(me.id(), roleCode) > 0) {
            throw new ForbiddenException("不能修改自己持有的角色（防自我提权）：请由其他管理员操作");
        }
    }

    private void validate(String roleCode, Set<String> perms) {
        if (!"ADMIN".equals(roleCode)) {
            for (String perm : perms) {
                if (perm.startsWith("sys:")) {
                    throw new BadRequestException("高危系统权限只能授予 ADMIN：" + perm);
                }
            }
        } else if (!perms.containsAll(ADMIN_REQUIRED)) {
            Set<String> missing = new TreeSet<>(ADMIN_REQUIRED);
            missing.removeAll(perms);
            throw new BadRequestException("ADMIN 角色必须保留系统写权限：" + String.join(", ", missing));
        }
    }

    private static Set<String> normalize(List<String> codes) {
        Set<String> out = new LinkedHashSet<>();
        if (codes == null) {
            return out;
        }
        for (String code : codes) {
            if (code != null && !code.isBlank()) {
                out.add(code.trim());
            }
        }
        return out;
    }

    private RoleRef requireRole(String roleCode) {
        String code = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);
        Long id = query.findRoleIdAnyStatus(code);
        if (id == null) {
            throw new NotFoundException("角色不存在：" + code);
        }
        Integer version = query.findRoleAuthVersion(id);
        String name = code;
        for (AdminViews.RoleView view : roles()) {
            if (view.code().equals(code)) {
                name = view.name();
                break;
            }
        }
        return new RoleRef(id, code, name, version == null ? 0 : version);
    }

    private record RoleRef(Long id, String code, String name, int version) {
    }
}
