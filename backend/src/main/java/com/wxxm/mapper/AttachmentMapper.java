package com.wxxm.mapper;

import com.wxxm.entity.Attachment;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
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

    // ================================================================ 上传与读取（`T-P310`）

    /**
     * 插入一行附件元数据。
     *
     * @param attachment 元数据（`storage_key`/`sha256`/`content_type` 全部由服务端生成）
     * @return 受影响行数（1）
     */
    @Insert("""
            INSERT INTO attachment (biz_type, biz_id, file_name, content_type, size_bytes, sha256,
                                    storage_key, uploaded_by, created_by, updated_by)
            VALUES (#{bizType}, #{bizId}, #{fileName}, #{contentType}, #{sizeBytes}, #{sha256},
                    #{storageKey}, #{uploadedBy}, #{createdBy}, #{updatedBy})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Attachment attachment);

    /**
     * 按主键读取（下载与归属校验的唯一入口）。
     *
     * @param id 附件 id
     * @return 元数据；不存在返回 null
     */
    @Select("SELECT id, biz_type, biz_id, file_name, content_type, size_bytes, sha256, storage_key, "
            + "uploaded_by, created_by, created_at, updated_by, updated_at FROM attachment WHERE id = #{id}")
    Attachment findById(@Param("id") Long id);

    /**
     * 某个存储键被多少行引用（`T-P316` 回滚清理的判定依据）。
     *
     * <p>内容寻址下同一 `storage_key` 可能被多行共享（实测 383 行只对应 15 个键）。
     * 因此"事务回滚要不要删文件"不能只看"是不是我刚写的"，还要看"现在有没有别人引用它"。
     *
     * @param storageKey 存储键
     * @return 引用行数（含逻辑删除行：它们仍可能被审计需要）
     */
    @Select("SELECT COUNT(*) FROM attachment WHERE storage_key = #{storageKey}")
    long countByStorageKey(@Param("storageKey") String storageKey);

    /**
     * 去重查询：同一上传人、同一 `biz_type`、仍处暂存态（`biz_id=0`）的同内容附件。
     *
     * <p>**只对暂存态去重**：已归属某单的同内容图仍允许再传一份（业务上"同一张图分别挂两个单"
     * 是合法诉求，去重会把两者绑成一行，后一个单的绑定必然失败）。这条边界与契约 §9 ⑨ 一致。
     *
     * @param uploader 上传人
     * @param sha256   内容哈希
     * @param bizType  业务类型
     * @return 已存在的暂存附件；无则 null
     */
    @Select("SELECT id, biz_type, biz_id, file_name, content_type, size_bytes, sha256, storage_key, "
            + "uploaded_by, created_by, created_at, updated_by, updated_at FROM attachment "
            + "WHERE uploaded_by = #{uploader} AND sha256 = #{sha256} AND biz_type = #{bizType} "
            + "AND biz_id = 0 ORDER BY id DESC LIMIT 1")
    Attachment findStagedBySha(@Param("uploader") String uploader,
                               @Param("sha256") String sha256,
                               @Param("bizType") Integer bizType);

    /**
     * 本单可见附件（工单详情只读补口，`ADR-0061`）。
     *
     * <p>口径 = **本单证据池**（`biz_type=1 AND biz_id=order.id`）+ **已改绑到本单任一诊断版本**的证据
     * （`biz_type=1 AND biz_id IN revisionIds`）+ **本单交付签名**（`biz_type=3 AND biz_id=order.id`）。
     * 质检图（`biz_type=2`）不在工单详情里展开：它属于轮次维度，挂在详情上会让"哪张图属于哪一轮"失真。
     *
     * @param orderId     工单 id
     * @param revisionIds 本单诊断版本 id（可为空集合，此时只查订单池与签名）
     * @return 按创建时间升序
     */
    @Select("""
            <script>
            SELECT id, biz_type, biz_id, file_name, content_type, size_bytes, sha256, storage_key,
                   uploaded_by, created_by, created_at, updated_by, updated_at
              FROM attachment
             WHERE (biz_type = 1 AND
                    (biz_id = #{orderId}
                     <if test="revisionIds != null and revisionIds.size() > 0">
                     OR biz_id IN
                       <foreach collection="revisionIds" item="rid" open="(" separator="," close=")">#{rid}</foreach>
                     </if>
                    ))
                OR (biz_type IN (3, 6) AND biz_id = #{orderId})
             ORDER BY id ASC
            </script>
            """)
    List<Attachment> findByOrder(@Param("orderId") Long orderId,
                                 @Param("revisionIds") List<Long> revisionIds);

    @Select("""
            <script>
            SELECT COUNT(*) FROM attachment
            WHERE biz_type = 6 AND biz_id = #{orderId} AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    long countWarrantyEvidence(@Param("orderId") Long orderId, @Param("ids") List<Long> ids);
}
