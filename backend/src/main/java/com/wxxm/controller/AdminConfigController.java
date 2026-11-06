package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.dto.admin.AdminRequests;
import com.wxxm.service.admin.ConfigCenterService;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 配置中心端点（`T-P616` / 5.2）。
 *
 * <p>权限：读 `sys:config:read`，写 `sys:config:write`（V17 只授予 ADMIN）。
 *
 * <p>**本端点不返回、也不接受任何密钥**：密钥类键在服务层被前缀黑名单拒绝，
 * 敏感项的"是否就绪"仍由 `/admin/system/status` 只读展示。
 */
@RestController
@RequestMapping("/admin/config")
public class AdminConfigController {

    private final ConfigCenterService service;

    public AdminConfigController(ConfigCenterService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('sys:config:read')")
    public R<List<AdminViews.ConfigView>> list() {
        return R.ok(service.list());
    }

    @GetMapping("/{key}/history")
    @PreAuthorize("hasAuthority('sys:config:read')")
    public R<List<AdminViews.ConfigHistoryView>> history(@PathVariable("key") String key) {
        return R.ok(service.history(key));
    }

    @PutMapping("/{key}")
    @PreAuthorize("hasAuthority('sys:config:write')")
    public R<AdminViews.ConfigView> update(@PathVariable("key") String key,
                                           @RequestBody(required = false) AdminRequests.ConfigUpdate body) {
        return R.ok(service.update(key, body));
    }

    @PostMapping("/{key}/rollback")
    @PreAuthorize("hasAuthority('sys:config:write')")
    public R<AdminViews.ConfigView> rollback(@PathVariable("key") String key,
                                             @RequestBody(required = false) AdminRequests.ConfigRollback body) {
        return R.ok(service.rollback(key, body));
    }
}
