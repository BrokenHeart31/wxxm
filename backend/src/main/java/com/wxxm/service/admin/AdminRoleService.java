package com.wxxm.service.admin;

import com.wxxm.mapper.AdminQueryMapper;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 角色与权限（`P6` 第一轮 / 4.2、4.3）。
 *
 * <p><b>本轮只做只读矩阵</b>：`sys_role_menu` 是 V9/V10/V13/V14/V16 维护的**静态授权**，
 * 若允许在线改，必须同时解决"令牌里的 perms 最长 30 分钟不变"的生效问题（否则管理员改了
 * 权限却看不出效果，或被降权的人仍能操作）。那是一次认证架构改动，不在本轮硬做。
 * 因此这里**诚实地**只提供：角色清单、权限矩阵、员工数、角色可见菜单。
 * 角色**分配**（user↔role）是受控的写操作，在 {@link AdminUserService#setRoles}。
 */
@Service
public class AdminRoleService {

    private final AdminQueryMapper query;

    public AdminRoleService(AdminQueryMapper query) {
        this.query = query;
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
}
