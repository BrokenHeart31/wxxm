package com.wxxm.common;

import com.wxxm.common.exception.BadRequestException;

/**
 * 分页参数（`api-spec §1`：`current` 从 1 起、`size` 默认 20、上限 100）。
 *
 * <p>**本类是分页口径的唯一实现**，所有列表端点都必须走它，禁止各端点自己 `(current-1)*size`。
 * 存在理由是两个已登记缺陷的同一根因：
 * <ul>
 *   <li>`QA115R2-D05`：极端页码下 `(current-1)*size` 溢出成负数，旧写法干脆
 *       `return PageResult.of(List.of(), 0L, ...)` —— **把 `total` 谎报成 0**。
 *       正确做法是**限幅 `offset`**：`total` 仍由真实 `COUNT(*)` 给出，只是当前页没有行。
 *       前端看到 `total > 0 && records.isEmpty()` 会知道"页码越界"，而不是"没有数据"；</li>
 *   <li>多端点各写一份校验，导致 `size=101` 有的拦有的不拦（同一类缺陷反复出现）。</li>
 * </ul>
 *
 * @param current 页码（1 起）
 * @param size    每页条数（1~100）
 * @param offset  已限幅的 SQL 偏移量（`≤ Integer.MAX_VALUE`，永不为负）
 */
public record PageQuery(long current, long size, int offset) {

    /** `size` 上限（`api-spec §1`）。 */
    public static final int MAX_SIZE = 100;
    /** `size` 默认值。 */
    public static final int DEFAULT_SIZE = 20;

    /**
     * 校验并计算分页参数。
     *
     * @param current 页码（≥1）
     * @param size    每页条数（1~100）
     * @return 分页参数
     * @throws BadRequestException `current < 1` 或 `size` 越界
     */
    public static PageQuery of(long current, long size) {
        if (size < 1 || size > MAX_SIZE) {
            throw new BadRequestException("size 必须在 1 ~ " + MAX_SIZE + " 之间");
        }
        if (current < 1) {
            throw new BadRequestException("current 必须大于等于 1");
        }
        return new PageQuery(current, size, offsetOf(current, size));
    }

    /**
     * 溢出安全的偏移量计算：**限幅而不是归零**。
     *
     * @param current 页码
     * @param size    每页条数
     * @return 偏移量（`≤ Integer.MAX_VALUE`）
     */
    static int offsetOf(long current, long size) {
        long raw;
        try {
            raw = Math.multiplyExact(current - 1, size);
        } catch (ArithmeticException overflow) {
            return Integer.MAX_VALUE;
        }
        if (raw < 0) {
            return Integer.MAX_VALUE;
        }
        return raw > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) raw;
    }
}
