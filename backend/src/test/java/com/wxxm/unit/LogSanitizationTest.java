package com.wxxm.unit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 日志脱敏的**静态回归防护**（`T-P307`）。
 *
 * <p>运行期 grep「日志里没有口令」只能证明"这一次没泄漏"；本测试检查**源码里的日志调用**，
 * 防止以后有人写出 {@code log.info("login {} {}", username, password)} 这种把凭证拼进日志的代码。
 *
 * <p>判据：任何 {@code log.info/warn/error/debug} 调用行，若同时出现敏感词
 * （password / authorization / cookie / jwt / secret / bearer），除非命中显式白名单
 * （如 {@code passwordChanged} 这类不含值的字段名），即判失败。
 *
 * <p>这是**保守**检查：宁可偶尔误报让人加白名单，也不放过一次真实泄漏。
 */
class LogSanitizationTest {

    private static final Path SRC = Path.of("src/main/java");

    /** 允许出现的"包含敏感词但不含敏感值"的标识（需逐条说明理由）。 */
    private static final List<String> ALLOW = List.of(
            "passwordChanged",      // 布尔标志，不含口令
            "passwordPolicy",       // 规则名
            "tokenType",            // "Bearer" 类型，不是令牌本身
            "tokenExpired",         // 布尔
            "refreshTokenTtl",      // 时长配置，不是令牌
            "authorizationHeader"   // 若只打"是否存在"的布尔，可在此登记
    );

    @Test
    @DisplayName("源码中的日志调用不得拼接口令/令牌/Authorization/Cookie")
    void logStatementsShouldNotReferenceSecrets() throws IOException {
        assertThat(Files.isDirectory(SRC)).as("源码目录 %s 不存在", SRC).isTrue();

        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SRC)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (!line.matches(".*\\blog\\.(info|warn|error|debug|trace)\\(.*")) {
                        continue;
                    }
                    String lower = line.toLowerCase();
                    boolean sensitive = lower.contains("password")
                            || lower.contains("authorization")
                            || lower.contains("cookie")
                            || lower.contains("jwt")
                            || lower.contains("bearer")
                            || lower.contains("secret");
                    if (!sensitive) {
                        continue;
                    }
                    boolean allowed = ALLOW.stream().anyMatch(a -> line.contains(a));
                    if (!allowed) {
                        violations.add(p.getFileName() + ":" + (i + 1) + "  " + line.trim());
                    }
                }
            }
        }

        assertThat(violations)
                .as("以下日志调用可能把凭证写进日志，请改为只记录 id/布尔/计数，或登记到 ALLOW 并说明理由")
                .isEmpty();
    }
}
