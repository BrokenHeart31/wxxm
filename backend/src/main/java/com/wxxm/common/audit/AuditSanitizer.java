package com.wxxm.common.audit;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 审计字段脱敏（纯函数，可单测）。
 *
 * <p>规则：key（小写）包含下列任一子串 -> 值替换为 ***。
 * 目的：即使调用方误传明文口令 / Token，也不会进日志（AGENTS 第 12 节）。
 */
public final class AuditSanitizer {

    private static final Set<String> SENSITIVE = Set.of(
            "password", "passwd", "pwd", "token", "secret", "credential", "authorization", "jwt");

    private AuditSanitizer() {
    }

    public static Map<String, Object> sanitize(Map<String, Object> detail) {
        if (detail == null || detail.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : detail.entrySet()) {
            String key = e.getKey();
            out.put(key, isSensitive(key) ? "***" : e.getValue());
        }
        return out;
    }

    public static boolean isSensitive(String key) {
        if (key == null) {
            return false;
        }
        String k = key.toLowerCase(Locale.ROOT);
        return SENSITIVE.stream().anyMatch(k::contains);
    }
}
