package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.service.admin.AdminRoleService;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 角色与权限矩阵端点（`P6` 第一轮 / 4.2、4.3）。
 *
 * <p>**只读**：角色清单、权限矩阵、权限点目录。在线改角色授权需要先解决
 * "令牌权限 30 分钟不变"的生效问题（ADR-0080 记录了为什么不在本轮硬做）。
 * 角色**分配**在 `/admin/users/{id}/roles`（受 sys:user:write 保护 + 自我提权守卫）。
 */
@RestController
@RequestMapping("/admin")
public class AdminRoleController {

    private final AdminRoleService service;

    public AdminRoleController(AdminRoleService service) {
        this.service = service;
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('sys:role:read')")
    public R<List<AdminViews.RoleView>> roles() {
        return R.ok(service.roles());
    }

    @GetMapping("/permissions")
    @PreAuthorize("hasAuthority('sys:role:read')")
    public R<List<AdminViews.PermissionGroup>> permissions() {
        return R.ok(service.catalog());
    }
}
