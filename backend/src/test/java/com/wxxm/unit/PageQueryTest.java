package com.wxxm.unit;

import com.wxxm.common.PageQuery;
import com.wxxm.common.exception.BadRequestException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 分页口径（`api-spec §1`）与 `QA115R2-D05` 的回归钉（纯函数，不连库）。
 *
 * <p>核心断言：**极端页码只限幅 `offset`，绝不把 `total` 谎报成 0**。
 * 旧的错误写法是 `if (offset > Integer.MAX_VALUE) return PageResult.of(List.of(), 0L, ...)`，
 * 它让"页码越界"看起来像"没有数据"，前端无法区分。
 */
class PageQueryTest {

    @Test
    @DisplayName("常规分页：offset = (current-1)*size")
    void shouldComputeOffset() {
        assertThat(PageQuery.of(1, 20).offset()).isZero();
        assertThat(PageQuery.of(2, 20).offset()).isEqualTo(20);
        assertThat(PageQuery.of(3, 10).offset()).isEqualTo(20);
        assertThat(PageQuery.of(1, 100).offset()).isZero();
    }

    @Test
    @DisplayName("极端页码：offset 限幅到 Integer.MAX_VALUE（绝不溢出成负数）")
    void shouldClampOffsetOnOverflow() {
        assertThat(PageQuery.of(Long.MAX_VALUE, 100).offset()).isEqualTo(Integer.MAX_VALUE);
        assertThat(PageQuery.of(Long.MAX_VALUE, 1).offset()).isEqualTo(Integer.MAX_VALUE);
        assertThat(PageQuery.of(Integer.MAX_VALUE, 100).offset()).isEqualTo(Integer.MAX_VALUE);
        assertThat(PageQuery.of(Integer.MAX_VALUE, 100).offset()).isNotNegative();
    }

    @Test
    @DisplayName("size 越界 / current < 1 -> 400（BadRequestException）")
    void shouldRejectIllegalPageParams() {
        assertThatThrownBy(() -> PageQuery.of(1, 0)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> PageQuery.of(1, 101)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> PageQuery.of(0, 20)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> PageQuery.of(-1, 20)).isInstanceOf(BadRequestException.class);
        // 边界值必须放行
        assertThat(PageQuery.of(1, 100).size()).isEqualTo(100);
        assertThat(PageQuery.of(1, 1).size()).isEqualTo(1);
    }
}
