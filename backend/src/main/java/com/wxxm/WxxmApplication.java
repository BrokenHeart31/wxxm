package com.wxxm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 数码设备售后维修与质保追溯平台 —— 后端入口。
 *
 * <p>骨架期只包含：统一响应/异常、认证与授权、RBAC 权限加载、审计扩展点、健康检查。
 * 业务端点（B2~B8）不在本任务范围内（TODO.md T-P104）。
 */
@SpringBootApplication
public class WxxmApplication {

    public static void main(String[] args) {
        SpringApplication.run(WxxmApplication.class, args);
    }
}
