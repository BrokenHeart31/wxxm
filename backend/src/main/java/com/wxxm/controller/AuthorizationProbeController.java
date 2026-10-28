package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 方法级鉴权探针（仅 dev / test profile）。
 *
 * <p>存在理由：骨架期没有真实业务端点，要证明"登录 -> 令牌 -> 方法级 @PreAuthorize -> 真实 401/403"
 * 这条链路走通，必须有一个需要指定权限码的受保护端点。
 * 它**不写库、不改状态、不授予任何权限**，只回显调用者身份；生产 profile 下不存在。
 *
 * <p>对应三层口径的**层 2**（鉴权链路）：TECH 应得 200，FIN / CS 应得 403，匿名应得 401。
 * 层 3（业务端到端）属 T-P108。
 */
@RestController
@RequestMapping("/probe")
@Profile({"dev", "test"})
public class AuthorizationProbeController {

    @GetMapping("/diagnosis-write")
    @PreAuthorize("hasAuthority('diagnosis:write')")
    public R<Map<String, String>> diagnosisWrite(@AuthenticationPrincipal AuthPrincipal principal) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("probe", "diagnosis:write");
        body.put("subject", principal == null ? "-"
                : (principal.username() != null ? principal.username() : principal.ptype() + ":" + principal.id()));
        return R.ok(body);
    }
}
