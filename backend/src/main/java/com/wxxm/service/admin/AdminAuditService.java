package com.wxxm.service.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.wxxm.common.JsonSupport;
import com.wxxm.vo.PageResult;
import com.wxxm.entity.SysAuditLog;
import com.wxxm.mapper.SysAuditLogMapper;
import com.wxxm.vo.admin.AdminViews;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 操作审计查询（`P6` 第一轮 / 4.5）。
 *
 * <p>数据源是 `sys_audit_log`（V16，只追加）。**只读**：本服务没有写路径，
 * 表上的触发器也会拒绝 UPDATE/DELETE。查询结果里的 `detail` 已在写入时脱敏
 * （口令/Token/密钥恒为 ***），这里不再二次处理，也不返回任何凭据。
 *
 * <p>刻意**不提供**"按客户手机号搜索"这类维度：审计页是管理工具，不是客户检索入口；
 * 需要追客户请走业务单据与工单详情（那里有权限与脱敏约束）。
 */
@Service
public class AdminAuditService {

    private static final Logger log = LoggerFactory.getLogger(AdminAuditService.class);
    private static final long MAX_PAGE_SIZE = 100;

    private final SysAuditLogMapper mapper;

    public AdminAuditService(SysAuditLogMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 审计分页查询。
     *
     * @param actor      操作人（包含匹配）
     * @param action     动作码前缀（如 sys.user）
     * @param result     OK / DENIED / FAILED
     * @param targetType USER / ROLE / BRANCH / CONFIG / SESSION
     * @param from       起始日期（含）
     * @param to         结束日期（含当天）
     */
    /**
     * 审计分页查询。
     *
     * <p>**为什么用独立事务（`REQUIRES_NEW` + 只读）**：审计写入走 `REQUIRES_NEW`（业务事务回滚也要留痕），
     * 因此在本事务的快照里**看不见**刚写入的审计行。审计页的语义是"看已经记录下来的事实"，
     * 必须读最新已提交状态；否则会出现"刚操作完，审计页查不到"（P1-1 的集成测试正是这样失败的）。
     * 独立只读事务会拿到新快照，且不影响调用方事务。
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public PageResult<AdminViews.AuditView> list(String actor, String action, String result, String targetType,
                                                 LocalDate from, LocalDate to, long current, long size) {
        long pageNo = Math.max(1, current);
        long pageSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);

        LambdaQueryWrapper<SysAuditLog> qw = Wrappers.lambdaQuery();
        if (actor != null && !actor.isBlank()) {
            qw.like(SysAuditLog::getActor, actor.trim());
        }
        if (action != null && !action.isBlank()) {
            qw.likeRight(SysAuditLog::getAction, action.trim());
        }
        if (result != null && !result.isBlank()) {
            qw.eq(SysAuditLog::getResult, result.trim().toUpperCase());
        }
        if (targetType != null && !targetType.isBlank()) {
            qw.eq(SysAuditLog::getTargetType, targetType.trim().toUpperCase());
        }
        if (from != null) {
            qw.ge(SysAuditLog::getOccurredAt, from.atStartOfDay());
        }
        if (to != null) {
            qw.lt(SysAuditLog::getOccurredAt, to.plusDays(1).atStartOfDay());
        }
        qw.orderByDesc(SysAuditLog::getId);

        Page<SysAuditLog> page = mapper.selectPage(new Page<>(pageNo, pageSize), qw);
        List<AdminViews.AuditView> rows = new ArrayList<>(page.getRecords().size());
        for (SysAuditLog row : page.getRecords()) {
            rows.add(toView(row));
        }
        return PageResult.of(rows, page.getTotal(), pageNo, pageSize);
    }

    private AdminViews.AuditView toView(SysAuditLog row) {
        return new AdminViews.AuditView(
                row.getId(), row.getOccurredAt(), row.getActor(), row.getActorRoles(), row.getAction(),
                row.getTargetType(), row.getTargetId(), row.getBranchId(), row.getResult(),
                row.getTraceId(), row.getIp(), parseDetail(row.getDetailJson()));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseDetail(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Object parsed = JsonSupport.fromJson(json);
            if (parsed instanceof Map<?, ?> map) {
                return new LinkedHashMap<>((Map<String, Object>) map);
            }
        } catch (RuntimeException ex) {
            log.debug("审计 detail 解析失败（忽略）：{}", ex.getMessage());
        }
        return Map.of();
    }

    /** 便于前端展示"今天"的边界口径。 */
    public static LocalDateTime startOfToday() {
        return LocalDate.now().atStartOfDay();
    }
}
