package com.wxxm.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 云端预算账本（`V15` / `ADR-0078`）。
 *
 * <p><b>唯一并发安全点</b>：{@link #lock} 用 `SELECT ... FOR UPDATE` 锁住账本行，
 * 调用方在持锁期间完成"读余额 → 判定 → 占额度"，从而把三步变成一个原子操作。
 * 任何"先查余额、再单独 UPDATE"的写法都会重新引入竞态。
 */
@Mapper
public interface AssistantBudgetAccountMapper {

    /**
     * 创建账本行（**普通 INSERT**，不是 INSERT IGNORE）。
     *
     * <p>为什么不用 `INSERT IGNORE` + `SELECT FOR UPDATE`：两者组合会在同一主键上
     * 产生"插入意向锁 + 记录锁"的交叉等待，并发预留时会互相死锁
     * （审测实测 5 并发下 4 个被映射成 409/4202）。改为"先锁，锁不到再插入，
     * 插入撞键就重试读"——只有一条加锁路径，不会形成环。
     *
     * @param key         账本键
     * @param initialUsed 期初已花费
     * @return 影响行数（1=创建成功；撞唯一键抛 DuplicateKeyException）
     */
    @Insert("""
            INSERT INTO assistant_budget_account (account_key, used_micros, reserved_micros)
            VALUES (#{key}, #{initialUsed}, 0)
            """)
    int insertRow(@Param("key") String key, @Param("initialUsed") long initialUsed);

    /**
     * 锁定并读取账本行（必须在事务内调用）。
     *
     * <p>这是预算并发安全的**唯一**加锁点：持锁期间完成"读余额 → 判定 → 占额度"。
     */
    @Select("""
            SELECT account_key AS accountKey, used_micros AS usedMicros, reserved_micros AS reservedMicros
              FROM assistant_budget_account
             WHERE account_key = #{key}
             FOR UPDATE
            """)
    BudgetAccountRow lock(@Param("key") String key);

    /** 只读账本行（**不加锁**；仅用于展示与状态快照，不能用于额度判定）。 */
    @Select("""
            SELECT account_key AS accountKey, used_micros AS usedMicros, reserved_micros AS reservedMicros
              FROM assistant_budget_account
             WHERE account_key = #{key}
            """)
    BudgetAccountRow find(@Param("key") String key);

    /** 占额度（调用方已持锁并完成额度判定）。 */
    @Update("""
            UPDATE assistant_budget_account
               SET reserved_micros = reserved_micros + #{amount}
             WHERE account_key = #{key}
            """)
    int addReserved(@Param("key") String key, @Param("amount") long amount);

    /** 结算：释放预留、累加实际花费（`reserved_micros >= 释放额` 作为兜底断言）。 */
    @Update("""
            UPDATE assistant_budget_account
               SET reserved_micros = reserved_micros - #{reserved},
                   used_micros = used_micros + #{used}
             WHERE account_key = #{key} AND reserved_micros >= #{reserved}
            """)
    int settle(@Param("key") String key, @Param("reserved") long reserved, @Param("used") long used);

    /** 只释放预留（调用未产生费用）。 */
    @Update("""
            UPDATE assistant_budget_account
               SET reserved_micros = reserved_micros - #{reserved}
             WHERE account_key = #{key} AND reserved_micros >= #{reserved}
            """)
    int release(@Param("key") String key, @Param("reserved") long reserved);

    /** 账本行（MyBatis 直接映射 public 字段）。 */
    class BudgetAccountRow {
        public String accountKey;
        public long usedMicros;
        public long reservedMicros;
    }
}
