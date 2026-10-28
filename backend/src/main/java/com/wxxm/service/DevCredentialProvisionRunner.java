package com.wxxm.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * 开发口令置备入口（T-P112）：**只有 dev profile + 显式开启**时才存在这个 bean。
 *
 * <p>用法（口令与账号只走环境变量，绝不写进仓库 / 命令行历史可见处）：
 * <pre>
 *   set DB_PASSWORD=***            （数据库口令，既有约定）
 *   set WXXM_DEV_PASSWORD=***      （本次要设置的口令）
 *   set WXXM_DEV_USERS=admin,tech01,cs01
 *   java -jar wxxm-backend.jar --spring.profiles.active=dev \
 *        --wxxm.dev.provision.enabled=true --spring.main.web-application-type=none
 * </pre>
 * 口令缺失 / 账号缺失即 fail-loud，不做"默认口令"兜底。
 */
@Component
@Profile("dev")
@ConditionalOnProperty(prefix = "wxxm.dev.provision", name = "enabled", havingValue = "true")
@Order(10)
public class DevCredentialProvisionRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevCredentialProvisionRunner.class);

    private final DevCredentialService devCredentialService;

    public DevCredentialProvisionRunner(DevCredentialService devCredentialService) {
        this.devCredentialService = devCredentialService;
    }

    @Override
    public void run(ApplicationArguments args) {
        String rawPassword = System.getenv("WXXM_DEV_PASSWORD");
        String usersCsv = System.getenv("WXXM_DEV_USERS");
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalStateException("WXXM_DEV_PASSWORD 未设置：开发口令置备必须显式提供口令（禁止默认口令兜底）");
        }
        if (usersCsv == null || usersCsv.isBlank()) {
            throw new IllegalStateException("WXXM_DEV_USERS 未设置：请显式列出要置备的账号（逗号分隔，例如 admin,tech01）");
        }
        List<String> users = Arrays.stream(usersCsv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        DevCredentialService.ProvisionReport report = devCredentialService.provision(users, rawPassword);
        log.info("dev credential provision finished: database={} users={} rows={}",
                report.database(), report.updatedUsers(), report.totalRows());
    }
}
