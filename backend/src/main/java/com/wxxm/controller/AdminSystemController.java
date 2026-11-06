package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.service.admin.AdminSystemService;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 系统概览与运行状态（`P6` 第一轮 / 4.6）。
 *
 * <p>两个端点分开：概览给"系统管理首页"，运行状态给"系统配置页"。
 * 它们都是**只读**；本轮不提供在线改配置（配置来自启动参数，见 AdminSystemService 的说明）。
 */
@RestController
@RequestMapping("/admin/system")
public class AdminSystemController {

    private final AdminSystemService service;

    public AdminSystemController(AdminSystemService service) {
        this.service = service;
    }

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('sys:config:read')")
    public R<AdminViews.Overview> overview() {
        return R.ok(service.overview());
    }

    @GetMapping("/status")
    @PreAuthorize("hasAuthority('sys:config:read')")
    public R<AdminViews.SystemView> status() {
        return R.ok(service.system());
    }
}
