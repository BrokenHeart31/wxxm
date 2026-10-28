package com.wxxm.common.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 默认审计实现：结构化写入应用日志（不落库、不含敏感值）。 */
@Component
public class LoggingAuditRecorder implements AuditRecorder {

    private static final Logger log = LoggerFactory.getLogger("wxxm.audit");

    @Override
    public void record(AuditEvent event) {
        if (event == null) {
            return;
        }
        Map<String, Object> detail = AuditSanitizer.sanitize(event.detail());
        log.info("audit actor={} action={} target={} detail={}",
                event.actor(), event.action(), nullToDash(event.target()), detail);
    }

    private static String nullToDash(String s) {
        return s == null ? "-" : s;
    }
}
