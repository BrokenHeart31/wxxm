package com.wxxm.mapper;

import com.wxxm.entity.QuoteVersion;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * `quote_version` 访问（DDL `V4__diagnosis_quote.sql` §3.14）。
 *
 * <p>**全部状态转换都是一次性条件 UPDATE**（`WHERE id=? AND status=?`），受影响 0 行即"版本已不在该状态"，
 * 必须翻译成 `4105`（报价失效或不可确认），不得返回 500。这是并发双发送 / 双确认的唯一收敛手段。
 *
 * <p>`snapshot_json` / `snapshot_hash` **在非 DRAFT 之后由触发器冻结**（`trg_quote_version_bu`），
 * 因此本接口刻意不提供"改内容"的方法——只有 {@link #overwriteDraft} 允许改 `status=1` 的行。
 */
@Mapper
public interface QuoteVersionMapper {

    String COLUMNS = "id, order_id, version_no, status, amount_net, tax_amount, amount_gross, tax_rate, "
            + "discount_pct, discount_amount, approval_id, snapshot_json, snapshot_hash, "
            + "supersedes_version_id, void_reason, void_note, sent_at, confirmed_by, confirmed_at, "
            + "created_by, created_at, updated_by, updated_at";

    /**
     * 插入新版本。
     *
     * @param version 版本（`status` 显式给 1）
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO quote_version (order_id, version_no, status, amount_net, tax_amount, amount_gross,
                                       tax_rate, discount_pct, discount_amount, approval_id,
                                       snapshot_json, snapshot_hash, supersedes_version_id, void_reason, void_note,
                                       created_by, created_at, updated_by, updated_at)
            VALUES (#{orderId}, #{versionNo}, #{status}, #{amountNet}, #{taxAmount}, #{amountGross},
                    #{taxRate}, #{discountPct}, #{discountAmount}, #{approvalId},
                    #{snapshotJson}, #{snapshotHash}, #{supersedesVersionId}, NULL, NULL,
                    #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(QuoteVersion version);

    /**
     * 按主键读取。
     *
     * @param id 版本 id
     * @return 版本；不存在返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM quote_version WHERE id = #{id}")
    QuoteVersion findById(@Param("id") Long id);

    /**
     * 取当前**活跃**版本（`status IN (1 DRAFT, 2 SENT)`，由 `uk_qv_active` 保证至多一行）。
     *
     * @param orderId 工单 id
     * @return 活跃版本；无则 null
     */
    @Select("SELECT " + COLUMNS + " FROM quote_version WHERE order_id = #{orderId} AND status IN (1,2) "
            + "ORDER BY version_no DESC LIMIT 1")
    QuoteVersion findActive(@Param("orderId") Long orderId);

    /**
     * 取本单最近一个**已确认**版本（`DELIVER` 应收计算用）。
     *
     * @param orderId 工单 id
     * @return 版本；无则 null
     */
    @Select("SELECT " + COLUMNS + " FROM quote_version WHERE order_id = #{orderId} AND status = 3 "
            + "ORDER BY version_no DESC LIMIT 1")
    QuoteVersion findLatestConfirmed(@Param("orderId") Long orderId);

    /**
     * 取指定状态的版本（用于"未确认版本作废"的分支）。
     *
     * @param orderId 工单 id
     * @param status  状态码
     * @return 版本；无则 null
     */
    @Select("SELECT " + COLUMNS + " FROM quote_version WHERE order_id = #{orderId} AND status = #{status} "
            + "ORDER BY version_no DESC LIMIT 1")
    QuoteVersion findByStatus(@Param("orderId") Long orderId, @Param("status") Integer status);

    /**
     * 下一个版本号（`COALESCE(MAX(version_no),0)+1`）。
     *
     * @param orderId 工单 id
     * @return 版本号
     */
    @Select("SELECT COALESCE(MAX(version_no), 0) + 1 FROM quote_version WHERE order_id = #{orderId}")
    int nextVersionNo(@Param("orderId") Long orderId);

    /**
     * 覆盖草稿（`status=1` 原地更新，`version_no` 不变；`approval_id` 置 NULL 因为价格已变）。
     *
     * @param id        版本 id
     * @param version   金额与快照载体（只取金额 / 快照字段）
     * @return 受影响行数（0 表示版本已不是草稿 → `4105`）
     */
    @Update("""
            UPDATE quote_version
               SET amount_net = #{v.amountNet},
                   tax_amount = #{v.taxAmount},
                   amount_gross = #{v.amountGross},
                   tax_rate = #{v.taxRate},
                   discount_pct = #{v.discountPct},
                   discount_amount = #{v.discountAmount},
                   approval_id = NULL,
                   snapshot_json = #{v.snapshotJson},
                   snapshot_hash = #{v.snapshotHash},
                   updated_by = #{v.updatedBy},
                   updated_at = NOW(3)
             WHERE id = #{id} AND status = 1
            """)
    int overwriteDraft(@Param("id") Long id, @Param("v") QuoteVersion version);

    /**
     * 发送：`1 DRAFT → 2 SENT`，落 `sent_at`（内容列不变，触发器要求非 DRAFT 后冻结）。
     *
     * @param id    版本 id
     * @param actor 操作者
     * @return 受影响行数（0 → `4105`）
     */
    @Update("UPDATE quote_version SET status = 2, sent_at = NOW(3), updated_by = #{actor}, "
            + "updated_at = NOW(3) WHERE id = #{id} AND status = 1")
    int sendOneShot(@Param("id") Long id, @Param("actor") String actor);

    /**
     * 确认：**一条 UPDATE 同写三列**（`status=3` + `confirmed_by` + `confirmed_at`），
     * 否则 `ck_qv_confirmed` 报 `3819` → 500（`C-28`）。
     *
     * @param id       版本 id
     * @param operator 确认操作人
     * @return 受影响行数（0 → `4105`）
     */
    @Update("UPDATE quote_version SET status = 3, confirmed_by = #{operator}, confirmed_at = NOW(3), "
            + "updated_by = #{operator}, updated_at = NOW(3) WHERE id = #{id} AND status = 2")
    int confirmOneShot(@Param("id") Long id, @Param("operator") String operator);

    /**
     * 客户拒绝：`2 SENT → 4 REJECTED`（`ck_qv_confirmed` 只约束 `3`，不涉及）。
     *
     * @param id    版本 id
     * @param actor 操作者
     * @return 受影响行数（0 → `4105`）
     */
    @Update("UPDATE quote_version SET status = 4, updated_by = #{actor}, updated_at = NOW(3) "
            + "WHERE id = #{id} AND status = 2")
    int rejectOneShot(@Param("id") Long id, @Param("actor") String actor);

    /**
     * 被新版本取代：`2 SENT → 6 SUPERSEDED`（`active_flag` 变 NULL，腾出 `uk_qv_active` 槽位）。
     *
     * <p>**必须先执行本方法再插入新草稿**，否则 `uk_qv_active` 必 `1062`（`endpoints-quote-part §1 ⑧`）。
     *
     * @param id         旧版本 id
     * @param voidReason 作废原因（被取代 = 5）
     * @param actor      操作者
     * @return 受影响行数
     */
    @Update("UPDATE quote_version SET status = 6, void_reason = #{voidReason}, updated_by = #{actor}, "
            + "updated_at = NOW(3) WHERE id = #{id} AND status = 2")
    int supersedeOneShot(@Param("id") Long id, @Param("voidReason") Integer voidReason,
                         @Param("actor") String actor);

    /**
     * 作废：`status IN (1,2,3) → 5 VOID`，写 `void_reason`（`ck_qv_void` 要求非空）。
     *
     * @param id         版本 id
     * @param voidReason 1 客户拒绝 / 2 诊断实质变更 / 3 订单取消 / 4 人工作废 / 5 被新版本取代
     * @param actor      操作者
     * @return 受影响行数（0 表示版本已不在可作废状态）
     */
    @Update("UPDATE quote_version SET status = 5, void_reason = #{voidReason}, updated_by = #{actor}, "
            + "updated_at = NOW(3) WHERE id = #{id} AND status IN (1,2,3)")
    int voidOneShot(@Param("id") Long id, @Param("voidReason") Integer voidReason,
                    @Param("actor") String actor);

    /**
     * 版本列表（`version_no DESC`，契约第三处排序例外）。
     *
     * @param orderId 工单 id
     * @param offset  偏移
     * @param size    条数
     * @return 版本列表
     */
    @Select("SELECT " + COLUMNS + " FROM quote_version WHERE order_id = #{orderId} "
            + "ORDER BY version_no DESC LIMIT #{offset}, #{size}")
    List<QuoteVersion> findPageDesc(@Param("orderId") Long orderId,
                                    @Param("offset") int offset,
                                    @Param("size") int size);

    /**
     * 版本总数。
     *
     * @param orderId 工单 id
     * @return 行数
     */
    @Select("SELECT COUNT(*) FROM quote_version WHERE order_id = #{orderId}")
    long countByOrder(@Param("orderId") Long orderId);
}
