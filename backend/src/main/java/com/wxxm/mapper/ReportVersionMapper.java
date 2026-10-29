package com.wxxm.mapper;

import com.wxxm.entity.ReportVersion;
import com.wxxm.vo.ReportRefRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * `report_version` 访问（`V6__qc_report.sql` §3.20；契约 `endpoints-qc-report.md §2`~`§5`）。
 *
 * <p>写纪律（与报价 `quote_version` 同构）：
 * <ul>
 *   <li>**内容列只在 `status=1` 可改**（`trg_report_version_bu` 冻结非草稿），所以"重建草稿"
 *       只能是 {@link #rebuildDraftContent} 这一条 `WHERE id=? AND status=1` 的 UPDATE；</li>
 *   <li>`uk_rv_order_ver(order_id, version_no)` 冲突 → 由调用方重试 1 次（此时应改走"原地重建"分支）；</li>
 *   <li>`ISSUED`/`VOID` 之后 **没有任何写方法**：本接口刻意不提供"改已签发报告"的入口（`R-I1`）。</li>
 * </ul>
 */
@Mapper
public interface ReportVersionMapper {

    String COLUMNS = "id, report_no, order_id, version_no, status, diagnosis_revision_id, quote_version_id, "
            + "qc_check_id, template_code, template_version, snapshot_json, content_hash, supersedes_version_id, "
            + "generated_by, generated_at, issued_by, issued_at, void_reason, "
            + "created_by, created_at, updated_by, updated_at";

    /**
     * 本单全部报告版本（`version_no DESC`，详情页 `reports[]` 用）。
     *
     * @param orderId 工单 id
     * @return 报告版本摘要
     */
    @Select("SELECT id, report_no, version_no, status, content_hash FROM report_version "
            + "WHERE order_id = #{orderId} ORDER BY version_no DESC")
    List<ReportRefRow> findByOrder(@Param("orderId") Long orderId);

    /**
     * 按主键读取完整行（`GET /reports/{id}` 与签发/渲染校验用）。
     *
     * @param id 报告版本 id
     * @return 报告版本；不存在返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM report_version WHERE id = #{id}")
    ReportVersion findById(@Param("id") Long id);

    /**
     * 取本单**当前草稿**（同一订单最多 1 个草稿，DDL 无唯一键故由服务层保证）。
     *
     * @param orderId 工单 id
     * @return 草稿；无则 null
     */
    @Select("SELECT " + COLUMNS + " FROM report_version WHERE order_id = #{orderId} AND status = 1 "
            + "ORDER BY version_no DESC LIMIT 1")
    ReportVersion findDraft(@Param("orderId") Long orderId);

    /**
     * 取本单指定版本的上一版本 id（`supersedes_version_id` 用）。
     *
     * @param orderId 工单 id
     * @return 最大 `version_no`；无行返回 0
     */
    @Select("SELECT COALESCE(MAX(version_no), 0) FROM report_version WHERE order_id = #{orderId}")
    int maxVersionNo(@Param("orderId") Long orderId);

    /**
     * 插入新版本（`status=1` DRAFT）。
     *
     * <p>`ck_rv_issued` / `ck_rv_void` 在 `status=1` 时不生效，故 `issued_*` / `void_reason` 留 NULL。
     *
     * @param version 报告版本（`reportNo`/`orderId`/`versionNo`/`templateCode`/`snapshotJson`/`contentHash`
     *                必填）
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO report_version (report_no, order_id, version_no, status, diagnosis_revision_id,
                                        quote_version_id, qc_check_id, template_code, template_version,
                                        snapshot_json, content_hash, supersedes_version_id,
                                        generated_by, generated_at, issued_by, issued_at, void_reason,
                                        created_by, created_at, updated_by, updated_at)
            VALUES (#{reportNo}, #{orderId}, #{versionNo}, 1, #{diagnosisRevisionId},
                    #{quoteVersionId}, #{qcCheckId}, #{templateCode}, #{templateVersion},
                    #{snapshotJson}, #{contentHash}, #{supersedesVersionId},
                    #{generatedBy}, NOW(3), NULL, NULL, NULL,
                    #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertDraft(ReportVersion version);

    /**
     * 原地重建草稿（**同一条 `status=1` 行**，`version_no` 与 `report_no` 不变）。
     *
     * <p>必须带 `AND status = 1`：触发器允许 DRAFT 改内容，但 `ISSUED`/`VOID` 一律拒绝。
     * 受影响 0 行 = 草稿已被并发签发/作废 → 调用方翻译成 `4102`（不可变对象被写），**不是 500**。
     *
     * @param version 新内容（`id` 必填）
     * @return 受影响行数
     */
    @Update("""
            UPDATE report_version
               SET diagnosis_revision_id = #{diagnosisRevisionId},
                   quote_version_id = #{quoteVersionId},
                   qc_check_id = #{qcCheckId},
                   template_code = #{templateCode},
                   template_version = #{templateVersion},
                   snapshot_json = #{snapshotJson},
                   content_hash = #{contentHash},
                   generated_by = #{generatedBy},
                   generated_at = NOW(3),
                   updated_by = #{generatedBy},
                   updated_at = NOW(3)
             WHERE id = #{id} AND status = 1
            """)
    int rebuildDraftContent(ReportVersion version);

    /**
     * 作废本单全部**草稿**报告（`ROLLBACK_STEP` B5 60→50 的副作用）。
     *
     * <p>`ck_rv_void`（`V6`）要求 `status=3` 时 `void_reason` 非空；`1 → 3` 是触发器允许的转换。
     *
     * @param orderId 工单 id
     * @param reason  作废原因（B5 固定 `B5 rollback`）
     * @param actor   操作者
     * @return 受影响行数（0 表示本来没有草稿，属正常业务）
     */
    @Update("""
            UPDATE report_version
               SET status = 3, void_reason = #{reason}, updated_by = #{actor}, updated_at = NOW(3)
             WHERE order_id = #{orderId} AND status = 1
            """)
    int voidDrafts(@Param("orderId") Long orderId, @Param("reason") String reason, @Param("actor") String actor);

    // ------------------------------------------------------------------ T-P212 追加（§2 生成 / §3 签发）

    /**
     * 下一个版本号（`COALESCE(MAX(version_no),0)+1`；**不回收作废版本的号**）。
     *
     * @param orderId 工单 id
     * @return 下一个版本号（无版本时为 1）
     */
    @Select("SELECT COALESCE(MAX(version_no), 0) + 1 FROM report_version WHERE order_id = #{orderId}")
    int nextVersionNo(@Param("orderId") Long orderId);

    /**
     * 本单最新版本（不区分状态；重出版本的 `supersedes_version_id` 指它）。
     *
     * @param orderId 工单 id
     * @return 最新版本；无版本返回 null
     */
    @Select("SELECT " + COLUMNS + " FROM report_version "
            + "WHERE order_id = #{orderId} ORDER BY version_no DESC LIMIT 1")
    ReportVersion findLatest(@Param("orderId") Long orderId);

    /**
     * INSERT 一个新版本（`status=1` 草稿，`status` 由入参给出以便与交付草稿共用）。
     *
     * @param version 版本（`reportNo`/`orderId`/`versionNo`/`status`/`template*`/`snapshotJson`/
     *                `contentHash`/`generatedBy`/`generatedAt`/`createdBy` 必填）
     * @return 影响行数（恒 1）
     */
    @Insert("""
            INSERT INTO report_version (report_no, order_id, version_no, status,
                                        diagnosis_revision_id, quote_version_id, qc_check_id,
                                        template_code, template_version, snapshot_json, content_hash,
                                        supersedes_version_id, generated_by, generated_at,
                                        created_by, created_at, updated_by, updated_at)
            VALUES (#{reportNo}, #{orderId}, #{versionNo}, #{status},
                    #{diagnosisRevisionId}, #{quoteVersionId}, #{qcCheckId},
                    #{templateCode}, #{templateVersion}, #{snapshotJson}, #{contentHash},
                    #{supersedesVersionId}, #{generatedBy}, #{generatedAt},
                    #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ReportVersion version);

    /**
     * **原地重建草稿**（同 `version_no` / 同 `report_no`，只换内容列 + 追溯三列）。
     *
     * <p>`WHERE id=? AND status=1` 是唯一守卫：0 行说明已不是草稿（已签发/已作废），
     * 调用方必须翻成 `4102`（不可变），**不得**改成"新建一版"来绕过。
     *
     * @param version 版本（`id`/内容列/`generated*`/`updatedBy` 必填）
     * @return 受影响行数（1 成功 / 0 已不是草稿）
     */
    @Update("""
            UPDATE report_version
               SET snapshot_json = #{snapshotJson},
                   content_hash = #{contentHash},
                   template_code = #{templateCode},
                   template_version = #{templateVersion},
                   diagnosis_revision_id = #{diagnosisRevisionId},
                   quote_version_id = #{quoteVersionId},
                   qc_check_id = #{qcCheckId},
                   generated_by = #{generatedBy},
                   generated_at = #{generatedAt},
                   updated_by = #{updatedBy},
                   updated_at = NOW(3)
             WHERE id = #{id}
               AND status = 1
            """)
    int updateDraft(ReportVersion version);

    /**
     * 签发：`1 → 2`（**一条** UPDATE 同写三列，满足 `ck_rv_issued`）。
     *
     * @param id       报告版本 id
     * @param issuedBy 签发人 username
     * @return 受影响行数（1 成功 / 0 已签发或已作废 → `4102`）
     */
    @Update("""
            UPDATE report_version
               SET status = 2,
                   issued_by = #{issuedBy},
                   issued_at = NOW(3),
                   updated_by = #{issuedBy},
                   updated_at = NOW(3)
             WHERE id = #{id}
               AND status = 1
            """)
    int issueOneShot(@Param("id") Long id, @Param("issuedBy") String issuedBy);
}
