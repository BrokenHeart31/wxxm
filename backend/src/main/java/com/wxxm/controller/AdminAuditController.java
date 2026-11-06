package com.wxxm.controller;

import com.wxxm.vo.PageResult;
import com.wxxm.common.R;
import com.wxxm.service.admin.AdminAuditService;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 操作审计查询（`P6` 第一轮 / 4.5）。只读，数据源为只追加的 `sys_audit_log`。
 */
@RestController
@RequestMapping("/admin/audit-logs")
public class AdminAuditController {

    private final AdminAuditService service;

    public AdminAuditController(AdminAuditService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('sys:audit:read')")
    public R<PageResult<AdminViews.AuditView>> list(
            @RequestParam(name = "actor", required = false) String actor,
            @RequestParam(name = "action", required = false) String action,
            @RequestParam(name = "result", required = false) String result,
            @RequestParam(name = "targetType", required = false) String targetType,
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size) {
        return R.ok(service.list(actor, action, result, targetType, from, to, current, size));
    }
}
