package com.wxxm.unit;

import com.wxxm.common.audit.AuditSanitizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 审计脱敏：口令 / Token / 密钥不得进日志。 */
class AuditSanitizerTest {

    @Test
    @DisplayName("敏感 key 一律替换为 ***，非敏感字段保留")
    void shouldMaskSensitiveKeys() {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("username", "tech01");
        in.put("password", "Secret#123");
        in.put("refreshToken", "eyJhbGciOi");
        in.put("jwtSecret", "abc");

        Map<String, Object> out = AuditSanitizer.sanitize(in);

        assertThat(out).containsEntry("username", "tech01");
        assertThat(out.get("password")).isEqualTo("***");
        assertThat(out.get("refreshToken")).isEqualTo("***");
        assertThat(out.get("jwtSecret")).isEqualTo("***");
    }

    @Test
    @DisplayName("null / 空 map 不抛错")
    void shouldHandleNull() {
        assertThat(AuditSanitizer.sanitize(null)).isEmpty();
        assertThat(AuditSanitizer.sanitize(Map.of())).isEmpty();
    }
}
