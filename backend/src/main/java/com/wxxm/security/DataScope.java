package com.wxxm.security;

import com.wxxm.common.exception.ForbiddenException;

import java.util.List;

/**
 * 数据范围（网点维度）判定结果的不可变载体（`ADR-0053` 配套基础设施，T-P107）。
 *
 * <p>口径（写死，不接受客户端输入）：
 * <ul>
 *   <li>{@code branchId} **只**从服务端主体（令牌 claims 的 {@code branchId}）推导，禁止来自请求体 / Header；</li>
 *   <li>{@code branchWide=true} 表示可跨网点访问，仅对 {@code ADMIN} / {@code MGR} 成立；</li>
 *   <li>{@code CUSTOMER} 是**主体类型**而不是 RBAC 角色：{@code branchId=null}、{@code branchWide=false}。</li>
 * </ul>
 *
 * @param subjectType STAFF / CUSTOMER（api-spec 第 2 节）
 * @param userId      STAFF 为 {@code sys_user.id}；CUSTOMER 为 {@code customer.id}
 * @param username    仅 STAFF 有（令牌 claims 不含 username，故可能为 null）
 * @param branchId    本人网点；CUSTOMER 恒为 null
 * @param branchWide  是否可跨网点（仅 ADMIN / MGR）
 * @param roles       角色码（CUSTOMER 恒为空）
 */
public record DataScope(String subjectType,
                        Long userId,
                        String username,
                        Long branchId,
                        boolean branchWide,
                        List<String> roles) {

    /** 可跨网点的角色码之一。 */
    public static final String ROLE_ADMIN = "ADMIN";
    /** 可跨网点的角色码之一。 */
    public static final String ROLE_MGR = "MGR";

    /** 归一化：roles 永不为 null，且不可被调用方修改。 */
    public DataScope {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }

    /** 是否员工主体。 */
    public boolean isStaff() {
        return AuthPrincipal.PTYPE_STAFF.equals(subjectType);
    }

    /**
     * 把"请求想查的网点"收敛成"本次允许查的网点"。
     *
     * <p>规则顺序固定：
     * <ol>
     *   <li>未指定 → 落到本人网点（`null` 表示主体无所属网点，由调用方决定 403）；</li>
     *   <li>请求的就是本人网点 → 放行；</li>
     *   <li>可跨网点（ADMIN / MGR）→ 放行任意网点；</li>
     *   <li>其余 → 越权，抛 {@link ForbiddenException}（真实 403，不是空列表）。</li>
     * </ol>
     *
     * @param requestedBranchId 客户端请求的网点 id（可为 null）
     * @return 实际允许查询的网点 id（可能为 null）
     * @throws ForbiddenException 跨网点访问且不具备跨网点权限
     */
    public Long resolveBranch(Long requestedBranchId) {
        if (requestedBranchId == null) {
            return branchId;
        }
        if (requestedBranchId.equals(branchId)) {
            return requestedBranchId;
        }
        if (branchWide) {
            return requestedBranchId;
        }
        throw new ForbiddenException("无权访问其它网点的数据");
    }
}
