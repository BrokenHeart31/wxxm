package com.wxxm.common.audit;

import java.util.Map;

/**
 * 审计事件（统一审计扩展点的数据载体）。
 *
 * @param actor  操作者 username（或 system / cli:*），由服务端判定，从不相信客户端
 * @param action 动作码，如 auth.login、auth.logout
 * @param target 操作对象（如 username），可为 null
 * @param detail 附加字段；禁止放口令 / Token / 哈希
 */
public record AuditEvent(String actor, String action, String target, Map<String, Object> detail) {

    public static AuditEvent of(String actor, String action, String target) {
        return new AuditEvent(actor, action, target, Map.of());
    }
}
