package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.dto.admin.AdminRequests;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.admin.AdminRoleService;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 角色与权限端点（`P6` 一轮只读矩阵；二轮 `T-P615` 增加在线改授权）。
 *
 * <p>读写分离：
 * <ul>
 *   <li>`GET /roles`、`GET /permissions` —— `sys:role:read`；</li>
 *   <li>`POST /roles/{code}/permissions/preview`、`PUT /roles/{code}/permissions` —— `sys:role:write`。</li>
 * </ul>
 *
 * <p>**为什么"预览"是 POST 而不是 GET**：它接受一个权限码集合（可能几十项），
 * 放查询串会撞长度限制且会进访问日志；预览不改库、可安全重放，用 POST 不违背语义。
 *
 * <p>角色**分配**（user↔role）在 `/admin/users/{id}/roles`：那是"给某个人换岗位"，
 * 与"改岗位本身的权限"是两类动作，各自独立权限码与审计动作码。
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

    /** 差异预览（不改库）。请求体可省略：省略时返回"当前权限集 + 影响面"。 */
    @PostMapping("/roles/{code}/permissions/preview")
    @PreAuthorize("hasAuthority('sys:role:write')")
    public R<AdminViews.RolePermissionPreview> preview(
            @PathVariable("code") String code,
            @RequestBody(required = false) AdminRequests.RolePermissions body,
            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(service.preview(code, body == null ? null : body.permCodes(), principal));
    }

    /** 提交授权变更（整体替换 + 代次 +1，旧令牌随即失效）。 */
    @PutMapping("/roles/{code}/permissions")
    @PreAuthorize("hasAuthority('sys:role:write')")
    public R<AdminViews.RolePermissionResult> update(
            @PathVariable("code") String code,
            @RequestBody(required = false) AdminRequests.RolePermissions body,
            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(service.update(code, body, principal));
    }
}
