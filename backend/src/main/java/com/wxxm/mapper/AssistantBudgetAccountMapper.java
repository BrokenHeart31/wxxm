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

    /** 确保账本行存在（幂等；并发插入用 INSERT IGNORE，不会报唯一键冲突）。 */
    @Insert("""
            INSERT IGNORE INTO assistant_budget_account (account_key, used_micros, reserved_micros)
            VALUES (#{key}, 0, 0)
            """)
    int ensure(@Param("key") String key);

    /** 锁定并读取账本行（必须在事务内调用）。 */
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
