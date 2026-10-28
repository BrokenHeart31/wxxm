package com.wxxm.common.audit;

/**
 * 统一审计扩展点。
 *
 * <p>骨架期只提供日志实现；order_status_log / approval_record 等业务流水由各自端点直接落库，
 * 不经本接口（避免"审计即业务"的混叠）。将来接入外部审计（文件 / 消息）只替换实现。
 */
public interface AuditRecorder {

    void record(AuditEvent event);
}
