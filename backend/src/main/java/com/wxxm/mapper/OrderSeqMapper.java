package com.wxxm.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 全局单号计数器（`V18` / `ADR-0084`）。
 *
 * <p><b>为什么是全局而不是按网点</b>：`repair_order.order_no`、`report_version.report_no`、
 * `after_sales_case.case_no` 都有**全局唯一键**。计数器若按网点各自从 1 开始，
 * 两个网点在同一天必然撞号（`Duplicate entry ... for key 'uk_ro_order_no'`），
 * 第二张单直接 500。单号空间是全局的，计数器就必须是全局的。
 *
 * <p><b>并发语义</b>：`INSERT ... ON DUPLICATE KEY UPDATE seq_value = seq_value + 1`
 * 在 InnoDB 里对当天那一行加排他锁，因此同一天的并发发号被串行化；
 * 锁随事务提交释放，多实例共享同一把锁。**不需要**额外 `SELECT ... FOR UPDATE`。
 *
 * <p>读回必须与自增同事务，否则会读到别人的号（与旧实现同一条纪律）。
 */
@Mapper
public interface OrderSeqMapper {

    /**
     * 当日计数 +1（首次调用插入 1）。
     *
     * @param actor 发号人（写 `updated_by`，不写口令等敏感值）
     * @return 受影响行数（1 = 插入，2 = 更新；0 表示异常）
     */
    @Insert("""
            INSERT INTO order_seq (seq_date, seq_value, created_by, updated_by)
            VALUES (CURDATE(), 1, #{actor}, #{actor})
            ON DUPLICATE KEY UPDATE
              seq_value = seq_value + 1,
              updated_by = #{actor},
              updated_at = NOW(3)
            """)
    int bumpToday(@Param("actor") String actor);

    /**
     * 读回当日序号（必须与 {@link #bumpToday} 同事务）。
     *
     * @return 当日序号；无行返回 null（正常流程不会发生）
     */
    @Select("SELECT seq_value FROM order_seq WHERE seq_date = CURDATE()")
    Integer currentSeq();
}
