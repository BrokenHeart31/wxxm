package com.wxxm.controller;

import com.wxxm.vo.PageResult;
import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.admin.AdminBranchService;
import com.wxxm.service.admin.AdminUserService;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 网点管理端点（`P6` 第一轮 / 4.4）。
 *
 * <p>只读：网点清单、角色分布、网点内员工。员工的网点调整走账户编辑端点
 * （`PATCH /admin/users/{id}`，字段 `branchId`），因为那属于"人"的属性变更。
 *
 * <p>不提供删除网点：网点编码进单号序列、停用会牵动在途工单与库存归属，
 * 业务规则未定前不开放（ADR-0080 记录了这个取舍）。
 */
@RestController
@RequestMapping("/admin/branches")
public class AdminBranchController {

    private final AdminBranchService branchService;
    private final AdminUserService userService;

    public AdminBranchController(AdminBranchService branchService, AdminUserService userService) {
        this.branchService = branchService;
        this.userService = userService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('sys:branch:read')")
    public R<List<AdminViews.BranchView>> list() {
        return R.ok(branchService.branches());
    }

    /** 网点内员工（复用账户列表视图与脱敏口径）。 */
    @GetMapping("/{id}/users")
    @PreAuthorize("hasAuthority('sys:branch:read')")
    public R<PageResult<AdminViews.UserView>> staff(@PathVariable("id") Long id,
                                                    @RequestParam(name = "current", defaultValue = "1") long current,
                                                    @RequestParam(name = "size", defaultValue = "50") long size,
                                                    @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(userService.list(null, null, id, null, current, size, principal));
    }
}
