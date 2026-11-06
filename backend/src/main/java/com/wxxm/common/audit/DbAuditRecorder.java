package com.wxxm.common.audit;

import com.wxxm.common.JsonSupport;
import com.wxxm.config.TraceIdFilter;
import com.wxxm.entity.SysAuditLog;
import com.wxxm.mapper.SysAuditLogMapper;
import com.wxxm.security.AuthPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 审计落库实现（`V16` / `ADR-0080`）：**日志 + 数据库双写**。
 *
 * <p>为什么双写：
 * <ul>
 *   <li>日志文件保留（既有排障习惯、TraceId 对齐），不推翻历史；</li>
 *   <li>数据库那份是可查询的那一份（4.5 节要求按人/时间/类型/目标/网点/结果检索）。</li>
 * </ul>
 *
 * <p><b>事务语义</b>：{@code REQUIRES_NEW} —— 业务事务回滚时，"尝试过的动作"仍要留痕
 * （安全审计要证明"有人试过"，而不只是"成功的那些"）。写入失败只记错误日志，
 * **不阻断业务**：审计组件不可用不应让维修工单停摆；可用性风险由监控承担。
 *
 * <p><b>脱敏</b>：detail 经 {@link AuditSanitizer} 过滤后才落库（口令/Token/密钥恒为 ***）。
 * 本类不接收客户端字段，actor 一律取服务端上下文。
 */
@Component
@Primary
public class DbAuditRecorder implements AuditRecorder {

    private static final Logger log = LoggerFactory.getLogger("wxxm.audit");
    private static final int DETAIL_MAX_CHARS = 2000;

    private final SysAuditLogMapper mapper;
    private final LoggingAuditRecorder logging;

    public DbAuditRecorder(SysAuditLogMapper mapper, LoggingAuditRecorder logging) {
        this.mapper = mapper;
        this.logging = logging;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(AuditEvent event) {
        logging.record(event);
        if (event == null || event.action() == null) {
            return;
        }
        try {
            SysAuditLog row = new SysAuditLog();
            row.setOccurredAt(LocalDateTime.now());
            row.setActor(event.actor() == null ? "system" : event.actor());
            row.setAction(event.action());
            row.setTargetType(typeOf(event.action()));
            row.setTargetId(event.target());
            row.setResult(resultOf(event.detail()));
            row.setTraceId(MDC.get(TraceIdFilter.MDC_TRACE_ID));
            row.setDetailJson(detailJson(event.detail()));

            AuthPrincipal principal = currentPrincipal();
            if (principal != null) {
                row.setBranchId(principal.branchId());
                if (principal.roles() != null && !principal.roles().isEmpty()) {
                    row.setActorRoles(String.join(",", principal.roles()));
                }
            }
            mapper.insert(row);
        } catch (RuntimeException ex) {
            // 审计不可用不得阻断业务；但必须留下可发现的错误
            log.error("审计落库失败 action={} actor={} err={}", event.action(), event.actor(), ex.getMessage());
        }
    }

    private static String detailJson(Map<String, Object> detail) {
        Map<String, Object> safe = AuditSanitizer.sanitize(detail);
        if (safe.isEmpty()) {
            return null;
        }
        String json = JsonSupport.toJson(safe);
        return json.length() > DETAIL_MAX_CHARS ? json.substring(0, DETAIL_MAX_CHARS) : json;
    }

    /** 结果口径：detail.result（OK/DENIED/FAILED）优先，缺省 OK。 */
    private static String resultOf(Map<String, Object> detail) {
        if (detail == null) {
            return "OK";
        }
        Object value = detail.get("result");
        if (value == null) {
            value = detail.get("outcome");
        }
        String text = value == null ? "OK" : String.valueOf(value).toUpperCase();
        return switch (text) {
            case "DENIED", "FORBIDDEN", "REJECTED" -> "DENIED";
            case "FAILED", "ERROR" -> "FAILED";
            default -> "OK";
        };
    }

    /** 动作码前缀 -> 目标类型（sys.user.create -> USER）。 */
    private static String typeOf(String action) {
        if (action == null) {
            return null;
        }
        String prefix = action.contains(".") ? action.substring(0, action.indexOf('.')) : action;
        return switch (prefix) {
            case "sys" -> "CONFIG";
            case "auth" -> "SESSION";
            default -> prefix.toUpperCase();
        };
    }

    private static AuthPrincipal currentPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthPrincipal principal) {
            return principal;
        }
        return null;
    }
}
