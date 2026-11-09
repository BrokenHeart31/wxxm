package com.wxxm.unit;

import com.wxxm.common.exception.BadRequestException;
import com.wxxm.mapper.AdminQueryMapper;
import com.wxxm.service.admin.LastAdminGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 最后管理员守卫的**纯逻辑**（`T-P620` / P0-1）。
 *
 * <p>这里只测"拿到当前读的 id 列表之后怎么判"，不测锁本身——锁是 InnoDB 行为，
 * 由 `tools/tests/p6r4-admin-concurrency.py` 在**两个实例**上实测（单元测试无法证明跨实例互斥）。
 *
 * <p>判据是**差集**而不是 `count <= 1`：并发场景下"总数"会变，真正要保证的是
 * "把本次要停用/降级的人排除后，仍然有人"。
 */
@DisplayName("T-P620 最后管理员守卫")
class LastAdminGuardTest {

    private final AdminQueryMapper query = mock(AdminQueryMapper.class);
    private final LastAdminGuard guard = new LastAdminGuard(query);

    @Test
    @DisplayName("ADMIN 角色行存在时，返回当前读的在用管理员 id")
    void loadsActiveAdminIdsAfterLocking() {
        when(query.lockAdminRoleRow()).thenReturn(1L);
        when(query.lockActiveAdminIds()).thenReturn(List.of(1L, 7L));

        assertThat(guard.lockAndLoadActiveAdminIds()).containsExactly(1L, 7L);
    }

    @Test
    @DisplayName("ADMIN 角色缺失必须 fail-loud，不能降级成“没有管理员所以放行”")
    void failsLoudWhenAdminRoleMissing() {
        when(query.lockAdminRoleRow()).thenReturn(null);

        assertThatThrownBy(guard::lockAndLoadActiveAdminIds)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN");
    }

    @Test
    @DisplayName("只剩自己一名管理员时，停用/降级被拒绝")
    void rejectsWhenTargetIsLastAdmin() {
        assertThatThrownBy(() -> guard.requireAnotherAdminRemains(List.of(5L), 5L, "最后一个"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("最后一个");
    }

    @Test
    @DisplayName("还有别人时可以停用/降级")
    void allowsWhenAnotherAdminRemains() {
        guard.requireAnotherAdminRemains(List.of(5L, 9L), 5L, "最后一个");
        guard.requireAnotherAdminRemains(List.of(5L, 9L, 11L), 9L, "最后一个");
    }

    @Test
    @DisplayName("目标不在在用管理员集合里时不算“最后一个”")
    void ignoresNonAdminTarget() {
        guard.requireAnotherAdminRemains(List.of(5L), 9L, "最后一个");
    }
}
