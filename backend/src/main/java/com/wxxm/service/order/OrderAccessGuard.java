package com.wxxm.service.order;

import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.DataScope;
import com.wxxm.security.DataScopeResolver;
import org.springframework.stereotype.Component;

/**
 * 工单的**访问控制**（权限层之外的"数据范围层"；`T-P107` 的 `DataScope` 在工单维度的落地）。
 *
 * <p>**单一口径**：网点与角色一律经 {@link DataScopeResolver#from} 推导（与 `GET /parts` 共用同一入口），
 * 本类**不直接读** {@code principal.roles()} / {@code principal.branchId()} 做判断——
 * 否则就会出现"两个端点两套网点口径"，这正是 `T-P107` 要防的重复实现。
 *
 * <p>口径（`endpoints-order.md` §2 ⑤ / §3 ⑤）：
 * <ul>
 *   <li>`CUSTOMER` 主体：只能看自己客户的单，看他人单返回 `404`（**不泄露存在性**，不是 403）；</li>
 *   <li>`TECH` / `CS` / `QC` / `WH`：只能看/改本网点（`order.branchId == scope.branchId`），跨网点 → **真实 403**；</li>
 *   <li>`MGR` / `ADMIN`：可跨网点（读 + 写，`DataScope.branchWide()` 已表达）；</li>
 *   <li>`FIN`：**只读全网点**——可跨网点读、不可写。这一条是本模块**显式追加**的口径，
 *       因为它与 `DataScope.branchWide()`（只含 ADMIN/MGR）不同，所以单独成方法并注明来源，
 *       **不要**把它合并进"读写同一个 boolean"（那样财务报表角色会意外获得跨网点写能力）。</li>
 * </ul>
 */
@Component
public class OrderAccessGuard {

    /** 可跨网点**只读**的角色（`FIN`：财务报表全网点只读，`api-spec §4.2`）。 */
    private static final String ROLE_FIN = "FIN";

    private final RepairOrderMapper repairOrderMapper;
    private final DataScopeResolver dataScopeResolver;

    public OrderAccessGuard(RepairOrderMapper repairOrderMapper, DataScopeResolver dataScopeResolver) {
        this.repairOrderMapper = repairOrderMapper;
        this.dataScopeResolver = dataScopeResolver;
    }

    /**
     * 取工单，不存在 → `404`。
     *
     * @param orderId 工单 id
     * @return 聚合根
     * @throws NotFoundException 不存在
     */
    public RepairOrder requireExisting(Long orderId) {
        RepairOrder order = orderId == null ? null : repairOrderMapper.findById(orderId);
        if (order == null) {
            throw new NotFoundException("工单不存在");
        }
        return order;
    }

    public RepairOrder lockExisting(Long orderId) {
        RepairOrder order = repairOrderMapper.lockById(orderId);
        if (order == null) {
            throw new NotFoundException("工单不存在");
        }
        return order;
    }

    public RepairOrder lockForWrite(Long orderId, AuthPrincipal principal) {
        RepairOrder order = lockExisting(orderId);
        requireWrite(order, principal);
        return order;
    }

    /**
     * 读权限校验（含 404 不泄露存在性）。
     *
     * @param order     工单
     * @param principal 已认证主体
     * @throws NotFoundException  `CUSTOMER` 访问他人工单
     * @throws ForbiddenException 员工跨网点且无跨网点读权限
     */
    public void requireRead(RepairOrder order, AuthPrincipal principal) {
        DataScope scope = dataScopeResolver.from(principal);
        if (!scope.isStaff()) {
            // 客户：只看自己的单；他人单一律 404（不泄露存在性，api-spec §9.1 第 16 行）
            if (!scope.userId().equals(order.customerId)) {
                throw new NotFoundException("工单不存在");
            }
            return;
        }
        if (canReadAcrossBranches(scope) || sameBranch(order, scope)) {
            return;
        }
        throw new ForbiddenException("无权访问其它网点的工单");
    }

    /**
     * 读权限的**布尔判定**（`P5 四轮` / `ADR-0077`）：与 {@link #requireRead} 同一口径，
     * 但不抛异常。用于把"工单访问权"作为**真实值**传给路由闸门，
     * 而不是在调用处写死 `true`。
     *
     * @param order     工单
     * @param principal 已认证主体
     * @return 是否可读
     */
    public boolean canRead(RepairOrder order, AuthPrincipal principal) {
        DataScope scope = dataScopeResolver.from(principal);
        if (!scope.isStaff()) {
            return order.customerId != null && scope.userId().equals(order.customerId);
        }
        return canReadAcrossBranches(scope) || sameBranch(order, scope);
    }

    /**
     * 写权限校验（员工专用；跨网点仅 `MGR` / `ADMIN`）。
     *
     * @param order     工单
     * @param principal 已认证主体
     * @throws ForbiddenException 客户主体调用 / 员工跨网点且无跨网点写权限
     */
    public void requireWrite(RepairOrder order, AuthPrincipal principal) {
        DataScope scope = dataScopeResolver.from(principal);
        if (!scope.isStaff()) {
            throw new ForbiddenException("客户主体不允许执行该操作");
        }
        if (scope.branchWide() || sameBranch(order, scope)) {
            return;
        }
        throw new ForbiddenException("无权修改其它网点的工单");
    }

    /**
     * 列表查询的网点过滤推导。
     *
     * @param requestedBranchId 客户端传的 `branchId`（可空）
     * @param principal         已认证主体
     * @return 实际过滤的网点 id；**null 表示不加网点过滤**
     * @throws ForbiddenException 非 `MGR`/`ADMIN` 传了 `branchId`；窄角色无所属网点
     */
    public Long listBranchFilter(Long requestedBranchId, AuthPrincipal principal) {
        DataScope scope = dataScopeResolver.from(principal);
        if (requestedBranchId != null) {
            if (!scope.branchWide()) {
                // 契约 §2 ④：branchId 仅 MGR/ADMIN 有效，其余传 → 403（含 FIN）
                throw new ForbiddenException("仅 MGR / ADMIN 可以使用 branchId 过滤");
            }
            return requestedBranchId;
        }
        if (canReadAcrossBranches(scope)) {
            return null;
        }
        Long own = scope.branchId();
        if (own == null) {
            throw new ForbiddenException("当前主体无所属网点，无法查询工单");
        }
        return own;
    }

    /** 本单是否属于该主体的网点。 */
    private static boolean sameBranch(RepairOrder order, DataScope scope) {
        return scope.branchId() != null && scope.branchId().equals(order.branchId);
    }

    /** 跨网点**读**：`DataScope.branchWide()`（ADMIN/MGR）+ 只读角色 `FIN`。 */
    private static boolean canReadAcrossBranches(DataScope scope) {
        return scope.branchWide() || scope.roles().contains(ROLE_FIN);
    }
}
