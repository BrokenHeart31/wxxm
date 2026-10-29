package com.wxxm.unit;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.LoggingAuditRecorder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * `auth.logout` / `auth.refresh` 审计行的**格式与脱敏**单测（QA115-D01 回归护栏第一层）。
 *
 * <p>这一层只钉"给定 AuditEvent，输出行是否含 actor / userId / jti"以及 `AuditSanitizer` 不会误脱敏这三个 key。
 * 真实 `AuthService.logout()` 路径的断言在 {@code it/AuthAuditIT}（第二层，必须存在，单测不能代替）。
 */
class LogoutAuditTest {

    private static final String AUDIT_LOGGER = "wxxm.audit";

    private ListAppender<ILoggingEvent> attach() {
        Logger logger = (Logger) LoggerFactory.getLogger(AUDIT_LOGGER);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private void detach(ListAppender<ILoggingEvent> appender) {
        ((Logger) LoggerFactory.getLogger(AUDIT_LOGGER)).detachAppender(appender);
    }

    private static List<String> messages(ListAppender<ILoggingEvent> appender) {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    @DisplayName("logout 审计行含 actor / userId / jti，且 actor 不是 null")
    void shouldFormatAuditLineWithActorAndUserId() {
        ListAppender<ILoggingEvent> appender = attach();
        try {
            new LoggingAuditRecorder().record(new AuditEvent("STAFF:9011", "auth.logout", "STAFF:9011",
                    Map.of("userId", 9011L, "jti", "jti-abc-123", "ip", "127.0.0.1")));
        } finally {
            detach(appender);
        }

        assertThat(messages(appender)).hasSize(1);
        String line = messages(appender).get(0);
        assertThat(line).contains("action=auth.logout");
        assertThat(line).contains("actor=STAFF:9011");
        assertThat(line).doesNotContain("actor=null");
        assertThat(line).contains("userId=9011");
        assertThat(line).contains("jti=jti-abc-123");
        assertThat(line).contains("ip=127.0.0.1");
        assertThat(line).contains("target=STAFF:9011");
    }

    @Test
    @DisplayName("refresh 审计行的 userId / oldJti / newJti 不被脱敏（脱敏只认 password/token/secret 等子串）")
    void shouldNotSanitizeJtiAndUserIdOnRefresh() {
        ListAppender<ILoggingEvent> appender = attach();
        try {
            new LoggingAuditRecorder().record(new AuditEvent("u1", "auth.refresh", "u1",
                    Map.of("userId", 9011L, "oldJti", "old-1", "newJti", "new-2", "ip", "127.0.0.1")));
        } finally {
            detach(appender);
        }

        String line = messages(appender).get(0);
        assertThat(line).contains("userId=9011");
        assertThat(line).contains("oldJti=old-1");
        assertThat(line).contains("newJti=new-2");
    }
}
