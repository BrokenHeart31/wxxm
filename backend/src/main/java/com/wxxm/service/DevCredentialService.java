package com.wxxm.service;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.config.WxxmDevProperties;
import com.wxxm.entity.SysUser;
import com.wxxm.mapper.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 开发期口令置备（T-P112）。
 *
 * <p>目的：让本地开发 / 答辩演示有**可控且可重复**的登录初始化方式，
 * 而**不是**把默认口令写进源码或种子。
 *
 * <p>七道闸门（顺序固定，任一不满足即中止）：
 * <ol>
 *   <li>prod profile 活跃 -> 拒绝（生产永不执行）</li>
 *   <li>wxxm.dev.provision.enabled=false -> 拒绝（默认关闭）</li>
 *   <li>口令策略（空 / 长度 / CHANGE_ME / 弱口令）</li>
 *   <li>SELECT DATABASE() 必须等于 wxxm.dev.provision.expected-database（默认 wxxm_test）</li>
 *   <li>账号必须**已存在且未软删**（只更新，不新建 —— 不产生重复用户）</li>
 *   <li>BCrypt(10) 编码，全项目唯一编码器</li>
 *   <li>口令与哈希**不进日志、不进审计、不进仓库**；只记录账号名与影响行数</li>
 * </ol>
 */
@Service
public class DevCredentialService {

    private static final Logger log = LoggerFactory.getLogger(DevCredentialService.class);

    private final SysUserMapper sysUserMapper;
    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final Environment environment;
    private final WxxmDevProperties properties;
    private final AuditRecorder auditRecorder;

    public DevCredentialService(SysUserMapper sysUserMapper,
                               JdbcTemplate jdbcTemplate,
                               PasswordEncoder passwordEncoder,
                               Environment environment,
                               WxxmDevProperties properties,
                               AuditRecorder auditRecorder) {
        this.sysUserMapper = sysUserMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.environment = environment;
        this.properties = properties;
        this.auditRecorder = auditRecorder;
    }

    /**
     * 置备指定账号的开发口令（幂等：只 UPDATE password_hash，不 INSERT）。
     *
     * @return 非敏感执行摘要（库名 + 账号 + 影响行数）
     */
    public ProvisionReport provision(List<String> usernames, String rawPassword) {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("拒绝执行：检测到 prod profile —— 开发口令置备禁止在生产配置下运行");
        }
        if (!properties.isEnabled()) {
            throw new IllegalStateException("拒绝执行：开发口令置备未启用（wxxm.dev.provision.enabled=false）");
        }
        PasswordPolicy.validate(rawPassword);

        String database;
        try {
            database = jdbcTemplate.queryForObject("SELECT DATABASE()", String.class);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("拒绝执行：无法确认当前数据库（连接失败），置备已中止", ex);
        }
        if (!properties.getExpectedDatabase().equals(database)) {
            throw new IllegalStateException("拒绝执行：当前库为 '" + database + "'，置备只允许在 '"
                    + properties.getExpectedDatabase() + "' 上执行");
        }

        List<String> targets = normalize(usernames);
        if (targets.isEmpty()) {
            throw new IllegalStateException("拒绝执行：未指定账号（WXXM_DEV_USERS 为空）");
        }

        // 先整体校验，再统一写入：避免"前三个账号改了、第四个报错"的半成品状态
        for (String username : targets) {
            SysUser user = sysUserMapper.findActiveByUsername(username);
            if (user == null) {
                throw new IllegalStateException("拒绝执行：账号不存在或已软删 '" + username
                        + "'（置备只更新既有账号，不新建账号，避免种子行数漂移）");
            }
        }

        MDC.put(AuditActor.MDC_ACTOR, "cli:provision");
        try {
            String hash = passwordEncoder.encode(rawPassword);
            List<String> updated = new ArrayList<>();
            int totalRows = 0;
            for (String username : targets) {
                SysUser user = sysUserMapper.findActiveByUsername(username);
                SysUser patch = new SysUser();
                patch.setId(user.getId());
                patch.setPasswordHash(hash);
                int rows = sysUserMapper.updateById(patch);
                if (rows != 1) {
                    throw new IllegalStateException("置备失败：账号 '" + username + "' 影响行数为 " + rows + "（期望 1）");
                }
                totalRows += rows;
                updated.add(username);
            }
            auditRecorder.record(new AuditEvent("cli:provision", "dev.provision.password", null,
                    Map.of("database", database, "users", updated, "rows", totalRows)));
            log.info("dev credential provision OK: database={} users={} rows={} encoder=BCrypt(10)",
                    database, updated, totalRows);
            return new ProvisionReport(database, updated, totalRows);
        } finally {
            MDC.remove(AuditActor.MDC_ACTOR);
        }
    }

    private static List<String> normalize(List<String> usernames) {
        if (usernames == null) {
            return List.of();
        }
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String raw : usernames) {
            if (raw != null && !raw.isBlank()) {
                set.add(raw.trim());
            }
        }
        return List.copyOf(set);
    }

    /** 非敏感执行摘要。 */
    public record ProvisionReport(String database, List<String> updatedUsers, int totalRows) {
    }
}
