package com.wxxm.controller;

import com.wxxm.common.QueryParams;
import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.DataScope;
import com.wxxm.security.DataScopeResolver;
import com.wxxm.service.PartQueryService;
import com.wxxm.vo.PageResult;
import com.wxxm.vo.PartItem;
import com.wxxm.vo.PartStockView;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.List;
import java.util.Set;

/**
 * 配件与库存查询端点（endpoints-quote-part §8 / §9；路径前缀由 `server.servlet.context-path=/api` 提供）。
 *
 * <p>鉴权两层：
 * <ol>
 *   <li>**权限层**：`@PreAuthorize("hasAuthority('part:read')")`（本仓库权限码即 authority，来自令牌 claims）；</li>
 *   <li>**数据范围层**：库存查询的 `branchId` 经 {@link DataScopeResolver} 收敛，
 *       跨网点且非 `MGR`/`ADMIN` → 真实 403（不是 200 + 空列表）。</li>
 * </ol>
 * `branch_id` **只**从服务端主体推导，绝不读请求体 / Header 里的任何身份字段。
 */
@RestController
@RequestMapping("/parts")
public class PartController {

    /** `GET /parts` 允许的查询参数（其余一律 400，见 {@link QueryParams} 与 `QA115R2-D04`）。 */
    private static final Set<String> LIST_ALLOWED = Set.of("current", "size", "keyword", "status", "deviceKind", "category", "orderId", "settlement");
    /** `GET /parts/{id}/stock` 允许的查询参数。 */
    private static final Set<String> STOCK_ALLOWED = Set.of("branchId");

    private final PartQueryService partQueryService;
    private final DataScopeResolver dataScopeResolver;

    public PartController(PartQueryService partQueryService, DataScopeResolver dataScopeResolver) {
        this.partQueryService = partQueryService;
        this.dataScopeResolver = dataScopeResolver;
    }

    /**
     * 配件主数据分页列表。
     *
     * @param current  页码（默认 1）
     * @param size     每页条数（默认 20，上限 100，超限 400）
     * @param keyword  模糊匹配 code / name（≤64，超长 400）
     * @param status   1 启用 / 0 停用（缺省不过滤）
     * @param principal 已认证主体（来自令牌）
     */
    @GetMapping
    @PreAuthorize("hasAuthority('part:read')")
    public R<PageResult<PartItem>> list(@RequestParam(name = "current", defaultValue = "1") long current,
                                       @RequestParam(name = "size", defaultValue = "20") long size,
                                       @RequestParam(name = "keyword", required = false) String keyword,
                                       @RequestParam(name = "status", required = false) Integer status,
                                       @RequestParam(required = false) String deviceKind,
                                       @RequestParam(required = false) String category,
                                       @RequestParam(required = false) Long orderId,
                                       @RequestParam(defaultValue = "false") boolean settlement,
                                       @RequestParam Map<String, String> params,
                                       @AuthenticationPrincipal AuthPrincipal principal) {
        // 未声明参数（sort / includeStock / orderBy…）一律 400，不再"静默忽略并 200"
        QueryParams.rejectUnknown(params, LIST_ALLOWED, "GET /parts");
        // 提前解析一次主体：未认证时给出 401 而不是静默按匿名处理
        dataScopeResolver.from(principal);
        return R.ok(partQueryService.listParts(keyword, status, current, size, deviceKind, category, orderId, settlement, principal));
    }

    /**
     * 单配件库存余额。
     *
     * @param id                配件 id（路径参数）
     * @param requestedBranchId 请求的网点 id（缺省 = 本人网点；跨网点且非 MGR/ADMIN → 403）
     * @param principal         已认证主体（来自令牌）
     */
    @GetMapping("/stocks")
    @PreAuthorize("hasAuthority('part:read')")
    public R<List<PartStockView>> stocks(@RequestParam("ids") List<Long> ids,
                                         @RequestParam Map<String, String> params,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        QueryParams.rejectUnknown(params, Set.of("ids"), "GET /parts/stocks");
        return R.ok(partQueryService.stocks(ids, dataScopeResolver.from(principal)));
    }

    @GetMapping("/{id}/stock")
    @PreAuthorize("hasAuthority('part:read')")
    public R<PartStockView> stock(@PathVariable("id") long id,
                                  @RequestParam(name = "branchId", required = false) Long requestedBranchId,
                                  @RequestParam Map<String, String> params,
                                  @AuthenticationPrincipal AuthPrincipal principal) {
        QueryParams.rejectUnknown(params, STOCK_ALLOWED, "GET /parts/{id}/stock");
        DataScope scope = dataScopeResolver.from(principal);
        return R.ok(partQueryService.stockOf(id, requestedBranchId, scope));
    }
}
