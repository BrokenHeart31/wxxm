package com.wxxm.mapper;

import com.wxxm.entity.KbDocument;
import com.wxxm.vo.KbIndexStats;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * `kb_document` 访问（`V10` / `T-P401`）。
 *
 * <p>检索可见性口径固定在 SQL 里：`status=2 AND enabled=1 AND deleted_at IS NULL`。
 * 任何"查知识"的入口都必须带这三条，**不允许**在服务层各写一遍（容易漏）。
 */
@Mapper
public interface KbDocumentMapper {

    @Insert("""
            INSERT INTO kb_document (title, doc_type, brand, device_model, doc_version, source,
                                     file_name, mime_type, size_bytes, file_hash, storage_key,
                                     status, chunk_count, enabled, created_by, updated_by)
            VALUES (#{title}, #{docType}, #{brand}, #{deviceModel}, #{docVersion}, #{source},
                    #{fileName}, #{mimeType}, #{sizeBytes}, #{fileHash}, #{storageKey},
                    #{status}, 0, 1, #{createdBy}, #{updatedBy})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KbDocument document);

    @Select("""
            SELECT id, title, doc_type, brand, device_model, doc_version, source, file_name, mime_type,
                   size_bytes, file_hash, storage_key, status, parse_error, chunk_count, embedding_model,
                   embedding_dim, parsed_at, indexed_at, enabled, created_by, created_at, updated_by,
                   updated_at, deleted_at
              FROM kb_document WHERE id = #{id} AND deleted_at IS NULL
            """)
    KbDocument findById(@Param("id") Long id);

    /** 幂等去重键：同一内容 + 同一版本只允许一条活跃记录。 */
    @Select("""
            SELECT id, title, doc_type, brand, device_model, doc_version, status, enabled, chunk_count
              FROM kb_document
             WHERE file_hash = #{fileHash} AND doc_version = #{docVersion} AND deleted_at IS NULL
             LIMIT 1
            """)
    KbDocument findActiveByHashAndVersion(@Param("fileHash") String fileHash,
                                          @Param("docVersion") String docVersion);

    /**
     * 同标题/品牌/型号下、**其它版本**的活跃文档（用于"新版本上线后停用旧版"）。
     *
     * <p>`<=>` 是 NULL 安全比较：品牌/型号为 NULL 的通用文档也参与同组判定。
     */
    @Select("""
            SELECT id, doc_version FROM kb_document
             WHERE title = #{title}
               AND brand <=> #{brand}
               AND device_model <=> #{deviceModel}
               AND doc_version <> #{docVersion}
               AND deleted_at IS NULL
               AND enabled = 1
            """)
    List<KbDocument> findOtherActiveVersions(@Param("title") String title,
                                             @Param("brand") String brand,
                                             @Param("deviceModel") String deviceModel,
                                             @Param("docVersion") String docVersion);

    /**
     * 列表查询（管理端）。
     *
     * @param keyword  标题/来源模糊匹配（可空）
     * @param status   状态过滤（可空）
     * @param docType  类型过滤（可空）
     * @param brand    品牌精确过滤（可空）
     * @param enabled  可用性过滤（可空）
     */
    @Select("""
            <script>
            SELECT id, title, doc_type, brand, device_model, doc_version, source, file_name, mime_type,
                   size_bytes, file_hash, storage_key, status, parse_error, chunk_count, embedding_model,
                   embedding_dim, parsed_at, indexed_at, enabled, created_by, created_at, updated_by,
                   updated_at, deleted_at
              FROM kb_document
             WHERE deleted_at IS NULL
             <if test="status != null"> AND status = #{status}</if>
             <if test="docType != null"> AND doc_type = #{docType}</if>
             <if test="brand != null and brand != ''"> AND brand = #{brand}</if>
             <if test="enabled != null"> AND enabled = #{enabled}</if>
             <if test="keyword != null and keyword != ''">
               AND (title LIKE CONCAT('%', #{keyword}, '%') OR source LIKE CONCAT('%', #{keyword}, '%'))
             </if>
             ORDER BY id DESC
             LIMIT #{size} OFFSET #{offset}
            </script>
            """)
    List<KbDocument> list(@Param("keyword") String keyword,
                          @Param("status") Integer status,
                          @Param("docType") Integer docType,
                          @Param("brand") String brand,
                          @Param("enabled") Integer enabled,
                          @Param("offset") int offset,
                          @Param("size") int size);

    @Select("""
            <script>
            SELECT COUNT(*) FROM kb_document
             WHERE deleted_at IS NULL
             <if test="status != null"> AND status = #{status}</if>
             <if test="docType != null"> AND doc_type = #{docType}</if>
             <if test="brand != null and brand != ''"> AND brand = #{brand}</if>
             <if test="enabled != null"> AND enabled = #{enabled}</if>
             <if test="keyword != null and keyword != ''">
               AND (title LIKE CONCAT('%', #{keyword}, '%') OR source LIKE CONCAT('%', #{keyword}, '%'))
             </if>
            </script>
            """)
    long count(@Param("keyword") String keyword,
               @Param("status") Integer status,
               @Param("docType") Integer docType,
               @Param("brand") String brand,
               @Param("enabled") Integer enabled);

    /**
     * 刷新品牌/型号规范化键（`V12`）。
     *
     * <p>为什么在索引事务里写：规范化规则只在应用侧有一份实现（`DeviceModelNormalizer`），
     * 每重建一次就把该文档的键对齐一次，历史数据不需要单独跑批处理。
     *
     * @param id        文档 id
     * @param brandNorm 品牌规范化键（可空）
     * @param modelNorm 型号规范化键（可空）
     * @return 受影响行数
     */
    @Update("""
            UPDATE kb_document SET brand_norm = #{brandNorm}, device_model_norm = #{modelNorm}
             WHERE id = #{id}
            """)
    int updateScopeNorm(@Param("id") Long id, @Param("brandNorm") String brandNorm,
                        @Param("modelNorm") String modelNorm);

    /**
     * 回收"索引中"状态超过租约的文档（`P1-06`）。
     *
     * <p>旧实现里进程崩溃会把文档永久留在 `status=1`：对检索不可见，而 `STALE` 的条件是
     * "失败或模型不一致"，同模型重建时选不中它，只能人工逐篇重建。
     * 现在把"索引中"视为一种带租约的临时态，超期即判失败（`status=3` + 原因），
     * 下次 `STALE` 自然会捡起来。
     *
     * @param cutoff 早于此刻的"索引中"视为中断
     * @param reason 写入 `parse_error` 的原因
     * @return 被回收的文档数
     */
    @Update("""
            UPDATE kb_document
               SET status = 3, chunk_count = 0, indexed_at = NULL,
                   parse_error = #{reason}, updated_at = NOW(3)
             WHERE status = 1 AND updated_at < #{cutoff} AND deleted_at IS NULL
            """)
    int resetStaleIndexing(@Param("cutoff") LocalDateTime cutoff, @Param("reason") String reason);

    /** 索引开始：置"索引中"，清掉上一次的失败原因。 */
    @Update("""
            UPDATE kb_document
               SET status = 1, parse_error = NULL, parsed_at = #{parsedAt},
                   updated_by = #{actor}, updated_at = NOW(3)
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markIndexing(@Param("id") Long id, @Param("parsedAt") LocalDateTime parsedAt,
                     @Param("actor") String actor);

    /** 索引成功：状态 2、块数、模型与维度、索引时间（同一条 UPDATE，避免半更新）。 */
    @Update("""
            UPDATE kb_document
               SET status = 2, parse_error = NULL, chunk_count = #{chunkCount},
                   embedding_model = #{embeddingModel}, embedding_dim = #{embeddingDim},
                   indexed_at = #{indexedAt}, updated_by = #{actor}, updated_at = NOW(3)
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markIndexed(@Param("id") Long id, @Param("chunkCount") int chunkCount,
                    @Param("embeddingModel") String embeddingModel,
                    @Param("embeddingDim") Integer embeddingDim,
                    @Param("indexedAt") LocalDateTime indexedAt,
                    @Param("actor") String actor);

    /** 索引失败：状态 3 + 原因（截断到 500，避免撑爆列）。 */
    @Update("""
            UPDATE kb_document
               SET status = 3, parse_error = #{parseError}, chunk_count = 0,
                   indexed_at = NULL, updated_by = #{actor}, updated_at = NOW(3)
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markFailed(@Param("id") Long id, @Param("parseError") String parseError,
                   @Param("actor") String actor);

    /** 启用/停用（停用 = status 4；启用 = 回到 2，要求 chunk 仍在）。 */
    @Update("""
            UPDATE kb_document
               SET enabled = #{enabled}, status = #{status},
                   updated_by = #{actor}, updated_at = NOW(3)
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int updateEnabled(@Param("id") Long id, @Param("enabled") int enabled,
                      @Param("status") int status, @Param("actor") String actor);

    /** 新版本上线后停用旧版本（只针对同一标题/品牌/型号组）。 */
    @Update("""
            UPDATE kb_document
               SET enabled = 0, status = 4, updated_by = #{actor}, updated_at = NOW(3)
             WHERE id = #{id} AND deleted_at IS NULL AND enabled = 1
            """)
    int supersede(@Param("id") Long id, @Param("actor") String actor);

    /**
     * 索引一致性统计（`T-P403` 二轮）：按"当前模型"把可用文档分成四类。
     *
     * <p>`stale` 的定义是关键：**已索引但用的是别的模型**。这些文档的片段在库里还在，
     * 但检索按模型过滤后看不到它们——必须让运维看得见"有多少知识因为换模型暂时不可检索"，
     * 否则切换模型就是一次无声的覆盖度下降。
     *
     * <p>只统计 `enabled=1`：停用文档本来就不参与检索，把它们算进 stale 会虚高告警。
     */
    @Select("""
            SELECT COUNT(*) AS total,
                   CAST(SUM(CASE WHEN status = 2 AND embedding_model = #{modelId}
                                       AND embedding_dim = #{dimension} THEN 1 ELSE 0 END) AS SIGNED) AS indexed,
                   CAST(SUM(CASE WHEN status = 2 AND (embedding_model IS NULL
                                                      OR embedding_model <> #{modelId}
                                                      OR embedding_dim IS NULL
                                                      OR embedding_dim <> #{dimension}) THEN 1 ELSE 0 END)
                        AS SIGNED) AS stale,
                   CAST(SUM(CASE WHEN status = 3 THEN 1 ELSE 0 END) AS SIGNED) AS failed,
                   CAST(SUM(CASE WHEN status IN (0, 1) THEN 1 ELSE 0 END) AS SIGNED) AS pending
              FROM kb_document
             WHERE deleted_at IS NULL AND enabled = 1
            """)
    KbIndexStats indexStats(@Param("modelId") String modelId, @Param("dimension") int dimension);

    /**
     * 批量重建的待办文档（`T-P403` 二轮）。
     *
     * <p>`scope=STALE` 只取"模型不一致或上次失败"的文档——这是**可恢复**的关键：
     * 中断后重跑同一条命令，只会继续处理没做完的部分，不会重复插入片段
     * （单篇替换本身是"先删后插"的单事务，见 `KnowledgeIndexStore#replaceIndex`）。
     *
     * @param scope      STALE / ALL / BRAND / DOC_TYPE
     * @param scopeValue BRAND 时为品牌，DOC_TYPE 时为类型码
     * @param modelId    当前模型标识
     * @param dimension  当前维度
     * @param limit      单次上限（防止一个请求跑几千篇）
     */
    @Select("""
            <script>
            SELECT id, title, doc_type, brand, device_model, doc_version, status, chunk_count,
                   embedding_model, embedding_dim
              FROM kb_document
             WHERE deleted_at IS NULL AND enabled = 1
             <if test="scope == 'BRAND'"> AND brand_norm = #{scopeValueNorm}</if>
             <if test="scope == 'DOC_TYPE'"> AND doc_type = CAST(#{scopeValue} AS SIGNED)</if>
             <if test="scope == 'STALE'">
               AND (status = 3 OR embedding_model IS NULL OR embedding_model &lt;&gt; #{modelId}
                    OR embedding_dim IS NULL OR embedding_dim &lt;&gt; #{dimension})
             </if>
             <if test="afterId != null"> AND id &gt; #{afterId}</if>
             ORDER BY id ASC
             LIMIT #{limit}
            </script>
            """)
    List<KbDocument> findRebuildBatch(@Param("scope") String scope,
                                      @Param("scopeValue") String scopeValue,
                                      @Param("scopeValueNorm") String scopeValueNorm,
                                      @Param("modelId") String modelId,
                                      @Param("dimension") int dimension,
                                      @Param("afterId") Long afterId,
                                      @Param("limit") int limit);

    /**
     * 本次重建的**总篇数**（管理端"剩余"的基数）。
     *
     * <p>表是文档级（n×10²~10³），一次 COUNT 可忽略；不像 `kb_chunk` 那样是数万行。
     */
    @Select("""
            <script>
            SELECT COUNT(*)
              FROM kb_document
             WHERE deleted_at IS NULL AND enabled = 1
             <if test="scope == 'BRAND'"> AND brand_norm = #{scopeValueNorm}</if>
             <if test="scope == 'DOC_TYPE'"> AND doc_type = CAST(#{scopeValue} AS SIGNED)</if>
             <if test="scope == 'STALE'">
               AND (status = 3 OR embedding_model IS NULL OR embedding_model &lt;&gt; #{modelId}
                    OR embedding_dim IS NULL OR embedding_dim &lt;&gt; #{dimension})
             </if>
            </script>
            """)
    long countRebuildCandidates(@Param("scope") String scope,
                                @Param("scopeValue") String scopeValue,
                                @Param("scopeValueNorm") String scopeValueNorm,
                                @Param("modelId") String modelId,
                                @Param("dimension") int dimension);
}
