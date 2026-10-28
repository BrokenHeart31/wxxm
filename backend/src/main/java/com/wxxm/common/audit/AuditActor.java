package com.wxxm.common.audit;

import com.wxxm.security.AuthPrincipal;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 当前操作者判定（服务端唯一来源）。
 *
 * <p>优先级：已认证主体 -> MDC actor（仅限 CLI / 后台任务显式标注） -> system。
 * 任何情况下都不读请求体里的 operator / createdBy / updatedBy（AGENTS 6.3、api-spec 第 1 节禁止字段）。
 */
public final class AuditActor {

    public static final String MDC_ACTOR = "actor";

    private AuditActor() {
    }

    public static String current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthPrincipal principal) {
            if (principal.username() != null && !principal.username().isBlank()) {
                return principal.username();
            }
            return principal.ptype() + ":" + principal.id();
        }
        String mdc = MDC.get(MDC_ACTOR);
        if (mdc != null && !mdc.isBlank()) {
            return mdc;
        }
        return "system";
    }
}
