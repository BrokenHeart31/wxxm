package com.wxxm.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 预算预留记录（`V15` / `ADR-0078`）。
 *
 * <p>一条预留 = 一次真实 Provider 调用。结算/释放都用 `WHERE status = 1` 条件更新，
 * 因此重复调用是幂等的（第二次影响 0 行）。
 */
@Mapper
public interface AssistantBudgetReservationMapper {

    @Insert("""
            INSERT INTO assistant_budget_reservation (reservation_no, request_id, attempt_no, provider, model,
                                                      day_key, month_key, reserved_micros, price_version,
                                                      currency, status, expires_at)
            VALUES (#{r.reservationNo}, #{r.requestId}, #{r.attemptNo}, #{r.provider}, #{r.model},
                    #{r.dayKey}, #{r.monthKey}, #{r.reservedMicros}, #{r.priceVersion},
                    #{r.currency}, 1, #{r.expiresAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "r.id", keyColumn = "id")
    int insert(@Param("r") BudgetReservationRow row);

    @Select("""
            SELECT id, reservation_no AS reservationNo, request_id AS requestId, attempt_no AS attemptNo,
                   provider, model, day_key AS dayKey, month_key AS monthKey,
                   reserved_micros AS reservedMicros, settled_micros AS settledMicros,
                   usage_estimated AS usageEstimated, price_version AS priceVersion, currency,
                   status, expires_at AS expiresAt
              FROM assistant_budget_reservation
             WHERE id = #{id}
            """)
    BudgetReservationRow findById(@Param("id") long id);

    /** 过期未结算的预留（进程崩溃/线程被杀留下的孤儿）。 */
    @Select("""
            SELECT id, reservation_no AS reservationNo, request_id AS requestId, attempt_no AS attemptNo,
                   provider, model, day_key AS dayKey, month_key AS monthKey,
                   reserved_micros AS reservedMicros, price_version AS priceVersion, currency,
                   status, expires_at AS expiresAt
              FROM assistant_budget_reservation
             WHERE status = 1 AND expires_at < NOW(3)
             ORDER BY day_key, id
             LIMIT 50
            """)
    List<BudgetReservationRow> findExpired();

    /** 结算（只有"预留中"可结算；返回 0 表示已被结算/释放 → 幂等）。 */
    @Update("""
            UPDATE assistant_budget_reservation
               SET status = 2, settled_micros = #{settled}, usage_estimated = #{estimated}
             WHERE id = #{id} AND status = 1
            """)
    int markSettled(@Param("id") long id, @Param("settled") long settled, @Param("estimated") boolean estimated);

    /** 释放（未产生费用）。 */
    @Update("""
            UPDATE assistant_budget_reservation
               SET status = 3, settled_micros = 0, usage_estimated = 0
             WHERE id = #{id} AND status = 1
            """)
    int markReleased(@Param("id") long id);

    /** 预留行（MyBatis 直接映射 public 字段）。 */
    class BudgetReservationRow {
        public Long id;
        public String reservationNo;
        public String requestId;
        public Integer attemptNo;
        public String provider;
        public String model;
        public String dayKey;
        public String monthKey;
        public long reservedMicros;
        public Long settledMicros;
        public Integer usageEstimated;
        public String priceVersion;
        public String currency;
        public Integer status;
        public java.time.LocalDateTime expiresAt;
    }
}
