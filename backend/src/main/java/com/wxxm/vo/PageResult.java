package com.wxxm.vo;

import java.util.List;

/**
 * 分页结果外壳（`{records,total,current,size,pages}`），与契约 §8 ⑩ / §10 ⑩ 同形。
 *
 * <p>`pages = ceil(total / size)`；`total = 0` 时 `pages = 0`（不是 1）。
 *
 * @param records 当前页记录
 * @param total   满足条件的总行数
 * @param current 当前页码（从 1 开始）
 * @param size    每页条数
 * @param pages   总页数
 * @param <T>     记录类型
 */
public record PageResult<T>(List<T> records, long total, long current, long size, long pages) {

    /** 统一构造入口：负责算 pages，避免每个端点各算一遍算错。 */
    public static <T> PageResult<T> of(List<T> records, long total, long current, long size) {
        long safeSize = size <= 0 ? 1 : size;
        long pages = total <= 0 ? 0 : (total + safeSize - 1) / safeSize;
        return new PageResult<>(records == null ? List.of() : records, total, current, size, pages);
    }
}
