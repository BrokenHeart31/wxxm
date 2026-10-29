package com.wxxm.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * `branch` 发号器访问（DDL `V1__infra_branch_rbac.sql` §3.1 的 `seq_date` / `seq_value`）。
 *
 * <p>发号语义（`endpoints-order.md §1 ⑧`、`C-13`）：
 * <ol>
 *   <li>`UPDATE branch SET seq_value = IF(seq_date = CURDATE(), seq_value + 1, 1), seq_date = CURDATE()`
 *       —— 该语句**持行锁**，把同网点的并发发号串行化；</li>
 *   <li>同事务 `SELECT seq_value` 读回；</li>
 *   <li>三类单号（`WX` / `WG` / `SH`）**共用**同一计数器，靠前缀区分故唯一；</li>
 *   <li>**禁止** `MAX(id)+1` 猜测、**禁止**第二个计数器。</li>
 * </ol>
 */
@Mapper
public interface BranchSeqMapper {

    /**
     * 当日计数 +1（跨日则重置为 1）；同时把 `seq_date` 推到今天。
     *
     * @param branchId 网点 id
     * @param actor    操作者（写 `updated_by`）
     * @return 受影响行数（0 表示网点不存在 → 由调用方翻译成内部错误）
     */
    @Update("""
            UPDATE branch
               SET seq_value = IF(seq_date = CURDATE(), seq_value + 1, 1),
                   seq_date = CURDATE(),
                   updated_by = #{actor},
                   updated_at = NOW(3)
             WHERE id = #{branchId}
            """)
    int bumpToday(@Param("branchId") Long branchId, @Param("actor") String actor);

    /**
     * 读回当前 `seq_value`（必须与 {@link #bumpToday} 同事务，否则读到别人的号）。
     *
     * @param branchId 网点 id
     * @return 当前序号；网点不存在返回 null
     */
    @Select("SELECT seq_value FROM branch WHERE id = #{branchId}")
    Integer currentSeq(@Param("branchId") Long branchId);
}
