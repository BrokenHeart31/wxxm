package com.wxxm.controller;

import com.wxxm.common.QueryParams;
import com.wxxm.common.R;
import com.wxxm.domain.device.DeviceModelCatalog;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.DataScopeResolver;
import com.wxxm.service.master.CustomerService;
import com.wxxm.service.master.DeviceService;
import com.wxxm.vo.CustomerListItem;
import com.wxxm.vo.DeviceItem;
import com.wxxm.vo.PageResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

/**
 * 主数据查询端点（`endpoints-quote-part.md §10` / `§11`；路径前缀由 `server.servlet.context-path=/api` 提供）。
 *
 * <p>控制器只做参数绑定（`AGENTS §6.1`）：校验、脱敏、分页全在 service。
 *
 * <p>`CUSTOMER` 主体访问 → **真实 403**：客户令牌的 `perms` 里没有 `customer:read` / `device:read`
 * （两个码都只授予员工角色，`api-spec §4.2`），因此 `@PreAuthorize` 天然拦住，
 * 不需要额外写"主体类型判断"分支（少一处可忘记的分支）。
 */
@RestController
public class MasterDataController {

    /** `GET /customers` 允许的查询参数。 */
    private static final Set<String> CUSTOMERS_ALLOWED = Set.of("current", "size", "keyword", "phone");
    /** `GET /devices` 允许的查询参数。 */
    private static final Set<String> DEVICES_ALLOWED = Set.of("current", "size", "sn", "customerId", "brand");

    private final CustomerService customerService;
    private final DeviceService deviceService;
    private final DataScopeResolver dataScopeResolver;

    public MasterDataController(CustomerService customerService, DeviceService deviceService,
                                DataScopeResolver dataScopeResolver) {
        this.customerService = customerService;
        this.deviceService = deviceService;
        this.dataScopeResolver = dataScopeResolver;
    }

    /**
     * 客户查询（建单时按姓名/手机号查已有客户，避免重复建档）。
     *
     * @param current   页码（默认 1）
     * @param size      每页条数（默认 20，上限 100）
     * @param keyword   姓名模糊
     * @param phone     手机号精确（≤20）
     * @param principal 已认证主体
     */
    @GetMapping("/customers")
    @PreAuthorize("hasAuthority('customer:read')")
    public R<PageResult<CustomerListItem>> listCustomers(
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "phone", required = false) String phone,
            @RequestParam Map<String, String> params,
            @AuthenticationPrincipal AuthPrincipal principal) {
        QueryParams.rejectUnknown(params, CUSTOMERS_ALLOWED, "GET /customers");
        dataScopeResolver.from(principal);
        return R.ok(customerService.list(current, size, keyword, phone));
    }

    /**
     * 设备查询（按 `sn` 精确查设备，用于建单复用与历史维修查询）。
     *
     * @param current   页码（默认 1）
     * @param size      每页条数（默认 20，上限 100）
     * @param sn        序列号精确
     * @param customerId 归属客户
     * @param brand     品牌模糊
     * @param principal 已认证主体
     */
    @GetMapping("/devices/model-match")
    @PreAuthorize("hasAnyAuthority('device:read', 'order:create', 'device:write')")
    public R<DeviceModelCatalog.Match> matchDevice(@RequestParam String brand, @RequestParam String model) {
        return R.ok(DeviceModelCatalog.match(brand, model));
    }

    @GetMapping("/devices")
    @PreAuthorize("hasAuthority('device:read')")
    public R<PageResult<DeviceItem>> listDevices(
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size,
            @RequestParam(name = "sn", required = false) String sn,
            @RequestParam(name = "customerId", required = false) Long customerId,
            @RequestParam(name = "brand", required = false) String brand,
            @RequestParam Map<String, String> params,
            @AuthenticationPrincipal AuthPrincipal principal) {
        QueryParams.rejectUnknown(params, DEVICES_ALLOWED, "GET /devices");
        dataScopeResolver.from(principal);
        return R.ok(deviceService.list(current, size, sn, customerId, brand));
    }
}
