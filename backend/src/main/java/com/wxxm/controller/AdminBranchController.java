package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.dto.admin.AdminRequests;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.admin.AdminBranchService;
import com.wxxm.service.admin.AdminUserService;
import com.wxxm.vo.PageResult;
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

import java.util.List;

/**
 * 网点管理端点（`P6` 一轮只读；二轮 `T-P616` 增加创建/改名/启停）。
 *
 * <p>权限：读 `sys:branch:read`，写 `sys:branch:write`（V17 只授予 ADMIN）。
 *
 * <p>**为什么没有 DELETE**：网点被历史工单引用，删除会制造孤儿数据；只提供停用，
 * 且停用有在途工单/在用员工/最后网点三道前置（见 `AdminBranchService`）。
 *
 * <p>员工网点调整仍走 `PATCH /admin/users/{id}` 的 `branchId`：那是"人"的属性变更，
 * 有独立的自我提权守卫与审计动作码，不塞进网点端点。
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

    /** 新建网点。 */
    @PostMapping
    @PreAuthorize("hasAuthority('sys:branch:write')")
    public R<AdminViews.BranchView> create(@RequestBody(required = false) AdminRequests.BranchCreate body) {
        return R.ok(branchService.create(body));
    }

    /** 改名（编码不可改；历史工单归属不受影响）。 */
    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('sys:branch:write')")
    public R<AdminViews.BranchView> rename(@PathVariable("id") Long id,
                                           @RequestBody(required = false) AdminRequests.BranchUpdate body) {
        return R.ok(branchService.rename(id, body));
    }

    /** 启用 / 停用。 */
    @PutMapping("/{id}/status")
    @PreAuthorize("hasAuthority('sys:branch:write')")
    public R<AdminViews.BranchView> status(@PathVariable("id") Long id,
                                           @RequestBody(required = false) AdminRequests.BranchStatus body) {
        return R.ok(branchService.setStatus(id, body));
    }
}
