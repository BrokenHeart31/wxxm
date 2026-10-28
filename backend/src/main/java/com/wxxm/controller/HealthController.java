package com.wxxm.controller;

import com.wxxm.common.R;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 运行诊断端点（运维用，不属于 37 个业务契约端点）。
 *
 * <p>恒返回 HTTP 200，真实状态放在 data 里：不引入新的 HTTP 语义/业务码（ADR-0044 只允许既定分层）。
 * 只暴露 UP/DOWN，不暴露版本号、连接串、堆栈。
 */
@RestController
public class HealthController {

    private final JdbcTemplate jdbcTemplate;

    public HealthController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/health")
    public R<Map<String, String>> health() {
        String database = "UP";
        try {
            jdbcTemplate.queryForObject("SELECT 1", Integer.class);
        } catch (RuntimeException ex) {
            database = "DOWN";
        }
        Map<String, String> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("database", database);
        return R.ok(body);
    }
}
