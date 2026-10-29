package com.wxxm.controller;

import com.wxxm.common.QueryParams;
import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.quote.QuoteService;
import com.wxxm.vo.PageResult;
import com.wxxm.vo.QuoteVersionVO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

/**
 * 报价端点（`docs/api/endpoints-quote-part.md` §1~§4）。
 *
 * <p>`reject` 端点的权限是**二选一**（`C-10`）：员工 `quote:confirm` 代客拒绝，或客户
 * `quote:reject:self` 本人拒绝。因为两条权限码都可能成立，`@PreAuthorize` 用 `or`；
 * "是否本人"的判定在 service 里做（只有令牌主体能回答）。
 */
@RestController
@RequestMapping("/orders/{id}/quotes")
public class QuoteController {

    /** `GET /orders/{id}/quotes` 允许的查询参数（`includeItems` 明确不接受）。 */
    private static final Set<String> LIST_ALLOWED = Set.of("current", "size");

    private final QuoteService quoteService;

    public QuoteController(QuoteService quoteService) {
        this.quoteService = quoteService;
    }

    /**
     * 新建 / 覆盖报价版本（`§1`）。
     */
    @PostMapping
    @PreAuthorize("hasAuthority('quote:create')")
    public R<Object> create(@PathVariable("id") Long id,
                            @RequestBody(required = false) String rawBody,
                            @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(quoteService.create(id, rawBody, idemKey, principal));
    }

    /**
     * 报价版本列表（`§2`）。
     */
    @GetMapping
    @PreAuthorize("hasAuthority('order:read') or hasAuthority('order:read:self')")
    public R<PageResult<QuoteVersionVO>> list(
            @PathVariable("id") Long id,
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size,
            @RequestParam Map<String, String> params,
            @AuthenticationPrincipal AuthPrincipal principal) {
        QueryParams.rejectUnknown(params, LIST_ALLOWED, "GET /orders/{id}/quotes");
        return R.ok(quoteService.list(id, current, size, principal));
    }

    /**
     * 发送报价（`§3`）：`DRAFT → SENT`。
     */
    @PostMapping("/{vid}/send")
    @PreAuthorize("hasAuthority('quote:send')")
    public R<Object> send(@PathVariable("id") Long id,
                          @PathVariable("vid") Long vid,
                          @RequestBody(required = false) String rawBody,
                          @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                          @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(quoteService.send(id, vid, rawBody, idemKey, principal));
    }

    /**
     * 客户拒绝报价（`§4`）：`SENT → REJECTED`，订单**留在 S30**。
     */
    @PostMapping("/{vid}/reject")
    @PreAuthorize("hasAuthority('quote:confirm') or hasAuthority('quote:reject:self')")
    public R<Object> reject(@PathVariable("id") Long id,
                            @PathVariable("vid") Long vid,
                            @RequestBody(required = false) String rawBody,
                            @RequestHeader(name = "Idempotency-Key", required = false) String idemKey,
                            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(quoteService.reject(id, vid, rawBody, idemKey, principal));
    }
}
