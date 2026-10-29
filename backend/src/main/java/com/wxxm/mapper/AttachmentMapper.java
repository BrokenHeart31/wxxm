package com.wxxm.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * `attachment` 的**绑定与计数**访问（DDL `V7__after_sales.sql` §3.23；`api-spec §1.1` 三态生命周期）。
 *
 * <p>三种 `biz_type=1` 状态（互斥，一个附件在任何时刻只有一个 owner）：
 * <ol>
 *   <li>暂存 `biz_id = 0` —— 仅 `uploaded_by` 本人可用；</li>
 *   <li>订单证据池 `biz_id = repair_order.id`；</li>
 *   <li>诊断证据 `biz_id = diagnosis_revision.id`。</li>
 * </ol>
 * 绑定一律**条件更新**，`0` 行即 `403`（非本人 / 已被他处认领 / 状态不符）—— 不能先查后写。
 */
@Mapper
public interface AttachmentMapper {

    /**
     * 建单认领：把 `biz_id=0` 的暂存附件绑到新单（成为"本单证据池"）。
     *
     * @param ids      附件 id 列表
     * @param orderId  新单 id
     * @param uploader 上传人（必须等于当前主体用户名）
     * @param actor    更新人
     * @return 受影响行数（必须等于 `ids.size()`，否则整体回滚 + 403）
     */
    @Update("""
            <script>
            UPDATE attachment
               SET biz_id = #{orderId}, updated_by = #{actor}, updated_at = NOW(3)
             WHERE id IN
               <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
               AND biz_type = 1
               AND biz_id = 0
               AND uploaded_by = #{uploader}
            </script>
            """)
    int claimForOrder(@Param("ids") List<Long> ids,
                      @Param("orderId") Long orderId,
                      @Param("uploader") String uploader,
                      @Param("actor") String actor);

    /**
     * 提交诊断时改绑：`biz_id IN (0, order.id)` → 新 `diagnosis_revision.id`（`C-01`）。
     *
     * <p>必须**先 INSERT 诊断拿到 id 再条件改绑**（同事务），否则会出现"证据挂在订单池但诊断已提交"的窗口。
     *
     * @param ids        附件 id 列表
     * @param revisionId 新诊断版本 id
     * @param orderId    本单 id（"本单证据池"也可升级为诊断证据）
     * @param uploader   上传人（必须等于当前主体用户名）
     * @param actor      更新人
     * @return 受影响行数（必须等于 `ids.size()`，否则整体回滚 + 403）
     */
    @Update("""
            <script>
            UPDATE attachment
               SET biz_id = #{revisionId}, updated_by = #{actor}, updated_at = NOW(3)
             WHERE id IN
               <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
               AND biz_type = 1
               AND biz_id IN (0, #{orderId})
               AND uploaded_by = #{uploader}
            </script>
            """)
    int rebindToRevision(@Param("ids") List<Long> ids,
                         @Param("revisionId") Long revisionId,
                         @Param("orderId") Long orderId,
                         @Param("uploader") String uploader,
                         @Param("actor") String actor);

    /**
     * 提交质检时改绑：`biz_type=2 AND biz_id=0` 的暂存质检图 → `qc_check.id`（`endpoints-qc-report.md §1 ⑤⑤`）。
     *
     * <p>`biz_type=2` **没有**暂存态（`api-spec §1.1`：只有 `biz_type=1` 有 `biz_id=0` 三态），
     * 但质检图在"轮次尚未创建"时也只能先落 `biz_id=0` 由本人持有；本方法把这种本人持有、
     * 尚未归属任何轮次的图一次性收到本轮次下。条件更新，0 行即 `403`（非本人 / 已归属其它轮次）。
     *
     * @param ids        附件 id 列表
     * @param qcCheckId  本轮次 id
     * @param uploader   上传人（必须等于当前主体用户名）
     * @param actor      更新人
     * @return 受影响行数（必须等于 `ids.size()`，否则整体回滚 + 403）
     */
    @Update("""
            <script>
            UPDATE attachment
               SET biz_id = #{qcCheckId}, updated_by = #{actor}, updated_at = NOW(3)
             WHERE id IN
               <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
               AND biz_type = 2
               AND biz_id = 0
               AND uploaded_by = #{uploader}
            </script>
            """)
    int bindQcAttachments(@Param("ids") List<Long> ids,
                          @Param("qcCheckId") Long qcCheckId,
                          @Param("uploader") String uploader,
                          @Param("actor") String actor);

    /**
     * 创建售后事件时绑定证据：`biz_type=4 AND biz_id=0 AND uploaded_by=本人 → case.id`
     * （`endpoints-qc-report.md §6 ⑦`）。
     *
     * <p>`biz_type=4` 与 `biz_type=2` 同理：售后图在事件尚未创建时只能先落 `biz_id=0` 由本人持有，
     * 本方法把这种本人持有、尚未归属任何事件的图一次性收到本事件下。条件更新，0 行即 `403`。
     *
     * @param ids    附件 id 列表
     * @param caseId 事件 id
     * @param uploader 上传人（必须等于当前主体用户名）
     * @param actor  更新人
     * @return 受影响行数（必须等于 `ids.size()`，否则整体回滚 + 403）
     */
    @Update("""
            <script>
            UPDATE attachment
               SET biz_id = #{caseId}, updated_by = #{actor}, updated_at = NOW(3)
             WHERE id IN
               <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
               AND biz_type = 4
               AND biz_id = 0
               AND uploaded_by = #{uploader}
            </script>
            """)
    int bindCaseAttachments(@Param("ids") List<Long> ids,
                            @Param("caseId") Long caseId,
                            @Param("uploader") String uploader,
                            @Param("actor") String actor);

    /**
     * 某诊断版本的证据张数（NFF 的 N3：`attachment WHERE biz_type=1 AND biz_id = revision.id`）。
     *
     * <p>**只在"已改绑到本版 `revision.id`"后才计入**：仍在 `order.id` 池或 `biz_id=0` 暂存态的图**不计入**
     * （`endpoints-order.md §12.3 N3` / `C-01`）。
     *
     * @param revisionId 诊断版本 id
     * @return 张数
     */
    @Select("SELECT COUNT(*) FROM attachment WHERE biz_type = 1 AND biz_id = #{revisionId}")
    long countEvidence(@Param("revisionId") Long revisionId);

    /**
     * 交付签名附件是否已绑定本单（`DELIVER` 前置：`biz_type=3 AND biz_id = order.id`）。
     *
     * @param orderId      工单 id
     * @param attachmentId 签名附件 id
     * @return 命中数（0 表示未绑定 / 不属本单）
     */
    @Select("SELECT COUNT(*) FROM attachment WHERE biz_type = 3 AND biz_id = #{orderId} AND id = #{attachmentId}")
    long countSignature(@Param("orderId") Long orderId, @Param("attachmentId") Long attachmentId);
}
