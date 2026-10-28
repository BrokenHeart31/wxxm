package com.wxxm.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 启动期结构就绪检查（只读，fail-loud）。
 *
 * <p>本应用**不迁移数据库**（spring.flyway.enabled=false，双入口禁令）：
 * 迁移只能由 db/scripts/migrate.sh 执行。因此启动时必须能读到 flyway_schema_history，
 * 且其中不得有 success=0 的失败记录；否则给出可诊断错误并拒绝启动，而不是静默降级。
 */
@Component
@Order(0)
public class SchemaReadinessChecker implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaReadinessChecker.class);

    private final JdbcTemplate jdbcTemplate;

    public SchemaReadinessChecker(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        Integer historyTable;
        try {
            historyTable = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'flyway_schema_history'
                    """, Integer.class);
        } catch (DataAccessException ex) {
            throw new IllegalStateException("数据库不可用或无权读取 information_schema：请检查 "
                    + "WXXM_DB_* / DB_PASSWORD 与网络连通性（本应用不会自动迁移）", ex);
        }
        if (historyTable == null || historyTable == 0) {
            throw new IllegalStateException("数据库未初始化：缺少 flyway_schema_history。"
                    + "请先执行 bash db/scripts/migrate.sh（本应用不自动迁移，spring.flyway.enabled=false）");
        }
        Integer failed = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0", Integer.class);
        if (failed != null && failed > 0) {
            throw new IllegalStateException("迁移历史存在失败记录（success=0，共 " + failed + " 条），拒绝启动："
                    + "请按 db/README.md 第 5 节 runbook 处理（清理半成品 -> flyway:repair -> migrate.sh）");
        }
        String current = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(version), '0') FROM flyway_schema_history WHERE success = 1", String.class);
        log.info("schema readiness OK: flyway_schema_history present, latest applied version={}", current);
    }
}
