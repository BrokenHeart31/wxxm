package com.wxxm.controller;

import com.wxxm.vo.PageResult;
import com.wxxm.common.R;
import com.wxxm.dto.admin.AdminRequests;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.admin.AdminUserService;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 员工账户管理端点（`P6` 第一轮 / 4.1）。
 *
 * <p>权限：读 `sys:user:read`，写 `sys:user:write`（V16 只授予 ADMIN）。
 *
 * <p>**为什么把"改状态 / 改角色 / 重置口令"拆成独立端点**：
 * 它们各自有独立的守卫（不能停用自己、不能改自己角色、最后一个管理员保护）与
 * 独立的审计动作码；混进一个 PATCH 里会让"谁在什么时候改了什么"变得不可判定。
 */
@RestController
@RequestMapping("/admin/users")
public class AdminUserController {

    private final AdminUserService service;

    public AdminUserController(AdminUserService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('sys:user:read')")
    public R<PageResult<AdminViews.UserView>> list(
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "roleCode", required = false) String roleCode,
            @RequestParam(name = "branchId", required = false) Long branchId,
            @RequestParam(name = "status", required = false) Integer status,
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size,
            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(service.list(keyword, roleCode, branchId, status, current, size, principal));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:user:read')")
    public R<AdminViews.UserView> detail(@PathVariable("id") Long id,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(service.detail(id, principal));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('sys:user:write')")
    public R<AdminViews.UserView> create(@RequestBody(required = false) AdminRequests.UserCreate body,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(service.create(body, principal));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:user:write')")
    public R<AdminViews.UserView> update(@PathVariable("id") Long id,
                                         @RequestBody(required = false) AdminRequests.UserUpdate body,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(service.update(id, body, principal));
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAuthority('sys:user:write')")
    public R<AdminViews.UserView> status(@PathVariable("id") Long id,
                                         @RequestBody(required = false) AdminRequests.UserStatus body,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        boolean enabled = body != null && body.enabled();
        return R.ok(service.setStatus(id, enabled, principal));
    }

    @PutMapping("/{id}/roles")
    @PreAuthorize("hasAuthority('sys:user:write')")
    public R<AdminViews.UserView> roles(@PathVariable("id") Long id,
                                        @RequestBody(required = false) AdminRequests.UserRoles body,
                                        @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(service.setRoles(id,
                body == null ? null : body.roleCodes(),
                body == null ? null : body.expectedVersion(),
                principal));
    }

    @PostMapping("/{id}/password-reset")
    @PreAuthorize("hasAuthority('sys:user:write')")
    public R<Map<String, Object>> resetPassword(@PathVariable("id") Long id,
                                                @RequestBody(required = false) AdminRequests.PasswordReset body) {
        service.resetPassword(id, body == null ? null : body.newPassword());
        // 明确不回显口令；只回"已重置"
        return R.ok(Map.of("reset", true));
    }

    /**
     * 强制下线（`T-P615` / 4.3）：只换代次，不动状态与角色。
     *
     * <p>与"停用"的区别：停用是业务决定（此人不能再用系统）；强制下线是安全动作
     * （怀疑令牌泄露、员工离岗未办交接），下一次登录仍可正常使用。
     */
    @PostMapping("/{id}/revoke-sessions")
    @PreAuthorize("hasAuthority('sys:user:write')")
    public R<Map<String, Object>> revokeSessions(@PathVariable("id") Long id,
                                                 @AuthenticationPrincipal AuthPrincipal principal) {
        service.revokeSessions(id, principal);
        return R.ok(Map.of("revoked", true));
    }
}
