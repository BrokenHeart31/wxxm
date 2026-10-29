package com.wxxm.unit;

import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.DataScope;
import com.wxxm.security.DataScopeResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 数据范围纯单测（T-P107）：`branchWide` 的四类角色、`resolveBranch` 的三条放行与一条拒绝。
 *
 * <p>覆盖的是"规则本身"，不碰数据库；接口级验证在 {@code it/DataScopeIT}。
 */
class DataScopeTest {

    private static final long BRANCH_MAIN = 1L;
    private static final long BRANCH_OTHER = 2L;

    private final DataScopeResolver resolver = new DataScopeResolver();

    private static AuthPrincipal staff(long id, String roleCode, Long branchId) {
        return new AuthPrincipal(AuthPrincipal.PTYPE_STAFF, id, "u" + id, "员工" + id, branchId,
                roleCode == null ? List.of() : List.of(roleCode), Set.of("part:read"), null);
    }

    private static AuthPrincipal customer(long id) {
        return new AuthPrincipal(AuthPrincipal.PTYPE_CUSTOMER, id, null, null, null, List.of(),
                Set.of("order:read:self"), null);
    }

    @Test
    @DisplayName("ADMIN / MGR -> branchWide=true（可跨网点）")
    void shouldMarkAdminAndManagerAsBranchWide() {
        assertThat(resolver.from(staff(1L, "ADMIN", BRANCH_MAIN)).branchWide()).isTrue();
        assertThat(resolver.from(staff(2L, "MGR", BRANCH_MAIN)).branchWide()).isTrue();
    }

    @Test
    @DisplayName("CS / TECH / QC / WH / FIN -> branchWide=false（仅本人网点）")
    void shouldNotMarkBusinessRolesAsBranchWide() {
        for (String role : List.of("CS", "TECH", "QC", "WH", "FIN")) {
            DataScope scope = resolver.from(staff(10L, role, BRANCH_MAIN));
            assertThat(scope.branchWide()).as("role=%s", role).isFalse();
            assertThat(scope.branchId()).as("role=%s", role).isEqualTo(BRANCH_MAIN);
        }
    }

    @Test
    @DisplayName("CUSTOMER 主体：不参与网点范围（branchId=null、branchWide=false）")
    void shouldTreatCustomerSubjectAsNoBranchScope() {
        DataScope scope = resolver.from(customer(9100L));

        assertThat(scope.isStaff()).isFalse();
        assertThat(scope.branchId()).isNull();
        assertThat(scope.branchWide()).isFalse();
        assertThat(scope.roles()).isEmpty();
        assertThat(scope.userId()).isEqualTo(9100L);
    }

    @Test
    @DisplayName("不传 branchId -> 落本人网点")
    void shouldDefaultToOwnBranchWhenRequestedIsNull() {
        DataScope scope = resolver.from(staff(11L, "TECH", BRANCH_MAIN));
        assertThat(scope.resolveBranch(null)).isEqualTo(BRANCH_MAIN);
    }

    @Test
    @DisplayName("请求本人网点 -> 放行（窄角色也放行）")
    void shouldAllowOwnBranchForNarrowRole() {
        DataScope scope = resolver.from(staff(12L, "CS", BRANCH_MAIN));
        assertThat(scope.resolveBranch(BRANCH_MAIN)).isEqualTo(BRANCH_MAIN);
    }

    @Test
    @DisplayName("MGR / ADMIN 请求其它网点 -> 放行")
    void shouldAllowAnyBranchForWideRole() {
        DataScope mgr = resolver.from(staff(13L, "MGR", BRANCH_MAIN));
        DataScope admin = resolver.from(staff(14L, "ADMIN", BRANCH_MAIN));

        assertThat(mgr.resolveBranch(BRANCH_OTHER)).isEqualTo(BRANCH_OTHER);
        assertThat(admin.resolveBranch(BRANCH_OTHER)).isEqualTo(BRANCH_OTHER);
    }

    @Test
    @DisplayName("窄角色请求其它网点 -> 抛 ForbiddenException（不是返回空结果）")
    void shouldThrowForbiddenOnCrossBranchForNarrowRole() {
        DataScope scope = resolver.from(staff(15L, "WH", BRANCH_MAIN));

        assertThatThrownBy(() -> scope.resolveBranch(BRANCH_OTHER))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("网点");
    }

    @Test
    @DisplayName("CUSTOMER 主体请求任意网点 -> 抛 ForbiddenException")
    void shouldThrowForbiddenForCustomerSubjectRequestingBranch() {
        DataScope scope = resolver.from(customer(9101L));

        assertThatThrownBy(() -> scope.resolveBranch(BRANCH_MAIN))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("无主体 -> 401（UnauthorizedException 兜底，不当匿名放行）")
    void shouldRejectNullPrincipal() {
        assertThatThrownBy(() -> resolver.from(null))
                .isInstanceOf(com.wxxm.common.exception.UnauthorizedException.class);
    }
}
