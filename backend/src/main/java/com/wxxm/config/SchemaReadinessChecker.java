package com.wxxm.config;

import com.wxxm.service.attachment.AttachmentStorage;
import com.wxxm.service.attachment.StorageException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 启动期自检（只读，fail-loud）——`T-P308`。
 *
 * <p>分三层，**任何 required 项失败都必须抛异常拒绝启动**，而不是降级或返回 500：
 * <ol>
 *   <li><b>配置层</b>：应用不得自己跑迁移（`spring.flyway.enabled` 必须为 false）；</li>
 *   <li><b>身份层</b>：连接身份不得是 {@code root}，且 `DATABASE()` 必须在允许列表内；
 *       应用账号一旦是 root，`R16` 的权限收敛就白做了；</li>
 *   <li><b>资源层</b>：`flyway_schema_history` 存在、无失败记录；附件存储后端可用
 *       （由 {@link AttachmentStorage#verifyAvailable()} 判定，本类**不认识**文件系统）。</li>
 * </ol>
 *
 * <p><b>权限边界（刻意不做）</b>：本检查**不查** `information_schema.TRIGGERS` 或任何 DEFINER——
 * 那需要额外权限，且属于 DBA/部署侧职责（见 `tools/check-definer.sh`）。
 * 应用账号只应做"自己能不能干活"的判断，不应承担数据库审计职责。
 *
 * <p><b>optional 依赖不在此处</b>：病毒扫描（`R49`）、对象存储（`R50`）、RAG 模型服务
 * 尚未部署，它们缺失**不应**阻止核心售后业务启动；其状态由健康端点展示，不进入启动门禁。
 */
@Component
@Order(0)
public class SchemaReadinessChecker implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaReadinessChecker.class);

    private final JdbcTemplate jdbcTemplate;
    private final AttachmentStorage attachmentStorage;
    private final boolean flywayEnabled;
    private final Set<String> allowedSchemas;

    public SchemaReadinessChecker(JdbcTemplate jdbcTemplate,
                                  AttachmentStorage attachmentStorage,
                                  @Value("${spring.flyway.enabled:false}") boolean flywayEnabled,
                                  @Value("${wxxm.db.allowed-schemas:wxxm_test}") String allowedSchemas) {
        this.jdbcTemplate = jdbcTemplate;
        this.attachmentStorage = attachmentStorage;
        this.flywayEnabled = flywayEnabled;
        this.allowedSchemas = Arrays.stream(allowedSchemas.split(","))
                .map(String::trim).filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    public void run(ApplicationArguments args) {
        // ---- 1) 配置：应用不得执行迁移（ADR-0043 双入口禁令）
        if (flywayEnabled) {
            throw new IllegalStateException("配置错误：spring.flyway.enabled=true。"
                    + "本应用不迁移数据库，迁移只能由 db/scripts/migrate.sh 执行（ADR-0043）");
        }

        // ---- 2) 身份：不是 root + schema 白名单
        String currentUser;
        String database;
        try {
            currentUser = jdbcTemplate.queryForObject("SELECT CURRENT_USER()", String.class);
            database = jdbcTemplate.queryForObject("SELECT DATABASE()", String.class);
        } catch (DataAccessException ex) {
            throw new IllegalStateException("数据库不可用或无权读取会话信息：请检查 "
                    + "WXXM_DB_USER / WXXM_DB_PASSWORD 与网络连通性（本应用不会自动迁移）", ex);
        }
        if (currentUser != null && currentUser.toLowerCase().startsWith("root@")) {
            throw new IllegalStateException("运行身份错误：当前连接身份是 " + currentUser
                    + "。应用必须以最小权限账号运行（wxxm_app，见 ADR-0064），"
                    + "否则 R16 的权限收敛失效");
        }
        if (database == null || !allowedSchemas.contains(database)) {
            throw new IllegalStateException("目标 schema 不在允许列表：DATABASE()=" + database
                    + "，允许 " + allowedSchemas + "。请检查 WXXM_DB_USER 的授权与连接串");
        }

        // ---- 3) 资源：迁移历史 + 附件根
        Integer historyTable;
        try {
            historyTable = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'flyway_schema_history'
                    """, Integer.class);
        } catch (DataAccessException ex) {
            throw new IllegalStateException("无权读取 information_schema：请确认账号对当前 schema 有 SELECT 授权", ex);
        }
        if (historyTable == null || historyTable == 0) {
            throw new IllegalStateException("数据库未初始化：缺少 flyway_schema_history。"
                    + "请先执行 bash db/scripts/migrate.sh（本应用不自动迁移）");
        }
        Integer failed = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0", Integer.class);
        if (failed != null && failed > 0) {
            throw new IllegalStateException("迁移历史存在失败记录（success=0，共 " + failed + " 条），拒绝启动："
                    + "请按 db/README.md 第 5 节 runbook 处理（清理半成品 -> flyway:repair -> migrate.sh）");
        }

        // RC1：V25 是员工认证的硬依赖。旧 schema 不能启动后才在首次登录返回 500。
        Integer authMigration = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version='25' AND success=1",
                Integer.class);
        if (authMigration == null || authMigration != 1) {
            throw new IllegalStateException("数据库缺少 V25 员工会话迁移，拒绝启动：请先执行 db/scripts/migrate.sh");
        }
        // 实际表存在、应用账号可读；防止迁移历史与当前结构不一致。
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sys_auth_session WHERE 1=0", Integer.class);

        // 附件存储：**委托给 provider**（T-P317）。本类不再自己碰 Path/Files——
        // 否则"启动自检认识本地盘"就成了第二处业务层与本地文件系统的耦合。
        try {
            attachmentStorage.verifyAvailable();
        } catch (StorageException ex) {
            throw new IllegalStateException("附件存储不可用（provider=" + attachmentStorage.provider()
                    + "）：" + ex.getMessage(), ex);
        }

        // 取"最后一条成功执行"的版本，而不是 MAX(version)：版本号是字符串，'9' > '10'
        String current = jdbcTemplate.queryForObject(
                "SELECT version FROM flyway_schema_history WHERE success = 1 AND version IS NOT NULL "
                        + "ORDER BY installed_rank DESC LIMIT 1",
                String.class);
        log.info("startup checks OK: user={} db={} schemaVersion={} attachmentStorage={}",
                currentUser, database, current, attachmentStorage.provider());
    }
}
