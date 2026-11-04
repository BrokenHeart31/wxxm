package com.wxxm.mapper;

import com.wxxm.entity.KbChunk;
import com.wxxm.vo.KbChunkRow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * `kb_chunk` 访问（`V10` / `T-P402` / `T-P403` / `P4` 四轮）。
 *
 * <p>检索候选的可见性条件与 {@link KbDocumentMapper} 保持一致（`status=2 / enabled=1 / 未删除`），
 * 并且只取 `block_type IN (1,2)`——章节父块不参与检索。
 *
 * <p><b>P4 四轮为什么改成"按主键游标分批"</b>：审测 `P1-01` 证明原实现
 * （`ORDER BY c.document_id, c.chunk_no LIMIT 2000`）在 5 万块时只覆盖前 40 篇文档，
 * 96% 的知识永远进不了候选集，而且"谁被覆盖"取决于导入顺序——越晚导入越搜不到。
 * 新实现不再设"取前 N 条"的上限，改为：
 * <ul>
 *   <li>`c.id > #{afterId} ORDER BY c.id LIMIT #{batchSize}`：主键范围扫描，
 *       无 filesort、无临时表，翻页成本与批次大小成正比；</li>
 *   <li>调用方（{@code KnowledgeRetriever}）流式消费每一批、只保留 Top-K，
 *       因此"全部候选都被打分"，但内存只与批次大小有关。</li>
 * </ul>
 *
 * <p>品牌/型号过滤走 `brand_norm` / `device_model_norm`（`V12`），
 * 由应用在导入/重建时写入 NFKC 规范化键；`NULL` 表示通用文档，仍然命中。
 */
@Mapper
public interface KbChunkMapper {

    /**
     * 批量插入（一篇文档一次往返）。
     *
     * <p>单条 SQL 的体量由调用方控制（分片 100 条/批），避免 `max_allowed_packet` 风险。
     */
    @Insert("""
            <script>
            INSERT INTO kb_chunk (document_id, parent_id, chunk_no, block_type, heading, section_path,
                                  content, content_hash, char_start, char_end, page_no, token_estimate,
                                  embedding_model, embedding_dim, embedding, embedding_norm)
            VALUES
            <foreach collection="chunks" item="c" separator=",">
              (#{c.documentId}, #{c.parentId}, #{c.chunkNo}, #{c.blockType}, #{c.heading}, #{c.sectionPath},
               #{c.content}, #{c.contentHash}, #{c.charStart}, #{c.charEnd}, #{c.pageNo}, #{c.tokenEstimate},
               #{c.embeddingModel}, #{c.embeddingDim}, #{c.embedding}, #{c.embeddingNorm})
            </foreach>
            </script>
            """)
    int insertBatch(@Param("chunks") List<KbChunk> chunks);

    /**
     * 单条插入（章节父块需要立即拿到自增 id，供子块 `parent_id` 使用）。
     *
     * @param chunk 块
     * @return 受影响行数（1）
     */
    @Insert("""
            INSERT INTO kb_chunk (document_id, parent_id, chunk_no, block_type, heading, section_path,
                                  content, content_hash, char_start, char_end, page_no, token_estimate,
                                  embedding_model, embedding_dim, embedding, embedding_norm)
            VALUES (#{documentId}, #{parentId}, #{chunkNo}, #{blockType}, #{heading}, #{sectionPath},
                    #{content}, #{contentHash}, #{charStart}, #{charEnd}, #{pageNo}, #{tokenEstimate},
                    #{embeddingModel}, #{embeddingDim}, #{embedding}, #{embeddingNorm})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertOne(KbChunk chunk);

    @Delete("DELETE FROM kb_chunk WHERE document_id = #{documentId}")
    int deleteByDocument(@Param("documentId") Long documentId);

    @Select("""
            SELECT id, document_id, parent_id, chunk_no, block_type, heading, section_path, content,
                   content_hash, char_start, char_end, page_no, token_estimate, embedding_model,
                   embedding_dim, embedding_norm, created_at
              FROM kb_chunk WHERE document_id = #{documentId}
             ORDER BY chunk_no ASC
            """)
    List<KbChunk> findByDocument(@Param("documentId") Long documentId);

    @Select("SELECT COUNT(*) FROM kb_chunk WHERE document_id = #{documentId} AND block_type IN (1,2)")
    long countSearchable(@Param("documentId") Long documentId);

    /**
     * 检索候选的**一批**（主键游标推进，不做相似度）。
     *
     * <p>与旧实现的区别：没有 "ORDER BY document_id, chunk_no LIMIT 2000" 这种
     * "按文档顺序截断"的逻辑——那会让 ID 大的文档永远进不了候选集（审测 `P1-01`）。
     * 这里只按主键顺序翻页，**全部符合可见性条件的块都会被返回一次**。
     *
     * <p><b>STRAIGHT_JOIN 不是风格问题，是执行计划问题</b>：不加它，优化器会因为 WHERE 里
     * 先出现 `d.` 的条件而选 `kb_document` 做驱动表，于是每一批都要把 5 万行 materialize 再
     * filesort（实测 25 s）；强制 `c` 在前后变成主键 range 扫描 + LIMIT 提前收敛（实测 0.45 s/批）。
     *
     * <p><b>只取 4 列</b>（id / 正文 / 向量 / 范数）：扫描阶段不需要标题与来源，
     * 那些留给 Top-K 回表（{@link #findRowsByIds}）。5 万行 × 18 列会让 MyBatis 为每行
     * 构造 6~8 个字符串，实测是检索耗时里最大的一块——而它们 99.9% 会被丢弃。
     *
     * <p>模型过滤仍然在 SQL 层（`embedding_model` + `embedding_dim`），
     * 因此一次检索的候选集**从构造上**只含单一模型、单一维度（`ADR-0071`）。
     *
     * @param brandNorm  品牌规范化键（null = 不按品牌过滤）
     * @param modelNorm  型号规范化键（null = 不按型号过滤）
     * @param docTypes   文档类型过滤（空 = 不过滤）
     * @param modelId    当前 embedding 模型标识
     * @param dimension  当前维度
     * @param afterId    上一批最后一个 chunk id（首批传 0）
     * @param batchSize  单批行数
     * @return 按 id 升序的一批候选
     */
    @Select("""
            <script>
            SELECT c.id AS chunk_id, c.content, c.embedding_dim, c.embedding, c.embedding_norm
              FROM kb_chunk c
              STRAIGHT_JOIN kb_document d ON d.id = c.document_id
             WHERE d.status = 2 AND d.enabled = 1 AND d.deleted_at IS NULL
               AND c.block_type IN (1,2)
               AND c.embedding_model = #{modelId}
               AND c.embedding_dim = #{dimension}
               AND c.id &gt; #{afterId}
             <if test="brandNorm != null and brandNorm != ''">
               AND (d.brand_norm IS NULL OR d.brand_norm = #{brandNorm})
             </if>
             <if test="modelNorm != null and modelNorm != ''">
               AND (d.device_model_norm IS NULL OR d.device_model_norm = #{modelNorm})
             </if>
             <if test="docTypes != null and docTypes.size() > 0">
               AND d.doc_type IN
               <foreach collection="docTypes" item="t" open="(" separator="," close=")">#{t}</foreach>
             </if>
             ORDER BY c.id ASC
             LIMIT #{batchSize}
            </script>
            """)
    List<KbChunkRow> findCandidateBatch(@Param("brandNorm") String brandNorm,
                                        @Param("modelNorm") String modelNorm,
                                        @Param("docTypes") List<Integer> docTypes,
                                        @Param("modelId") String modelId,
                                        @Param("dimension") int dimension,
                                        @Param("afterId") long afterId,
                                        @Param("batchSize") int batchSize);

    /**
     * 按 id 取回少量命中行（Top-K 回表）。
     *
     * <p>流式扫描只保留 id 与得分，最后用这一条把 Top-K 的正文/元数据取回来，
     * 避免把 5 万块的内容常驻内存。
     *
     * @param ids 片段 id（非空）
     * @return 行（顺序不保证）
     */
    @Select("""
            <script>
            SELECT c.id AS chunk_id, c.document_id, c.parent_id, c.chunk_no, c.block_type,
                   c.heading, c.section_path, c.content, c.page_no,
                   c.embedding_model, c.embedding_dim, c.embedding_norm,
                   d.title AS doc_title, d.doc_type, d.doc_version, d.brand, d.device_model,
                   d.brand_norm, d.device_model_norm, d.source
              FROM kb_chunk c
              JOIN kb_document d ON d.id = c.document_id
             WHERE c.id IN
             <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<KbChunkRow> findRowsByIds(@Param("ids") List<Long> ids);

    /** 当前模型下可检索的片段总数（索引状态接口用；不含其它模型的块）。 */
    @Select("""
            SELECT COUNT(*)
              FROM kb_chunk c
              JOIN kb_document d ON d.id = c.document_id
             WHERE d.status = 2 AND d.enabled = 1 AND d.deleted_at IS NULL
               AND c.block_type IN (1,2)
               AND c.embedding_model = #{modelId} AND c.embedding_dim = #{dimension}
            """)
    long countSearchableByModel(@Param("modelId") String modelId, @Param("dimension") int dimension);
}
