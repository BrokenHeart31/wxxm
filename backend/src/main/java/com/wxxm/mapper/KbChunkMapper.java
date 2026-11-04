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
 * `kb_chunk` 访问（`V10` / `T-P402` / `T-P403`）。
 *
 * <p>检索候选的可见性条件与 {@link KbDocumentMapper} 保持一致（`status=2 / enabled=1 / 未删除`），
 * 并且只取 `block_type IN (1,2)`——章节父块不参与检索。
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
     * 检索候选（按可见性与元数据过滤，**不做相似度**）。
     *
     * <p>品牌/型号过滤采用"精确匹配 **或** 通用文档（NULL）"：维修手册常有不分型号的通用章节，
     * 一刀切排除会让通用 SOP 永远搜不到。上限由服务层传入（防止全表载入堆）。
     */
    @Select("""
            <script>
            SELECT c.id AS chunk_id, c.document_id, c.parent_id, c.chunk_no, c.block_type,
                   c.heading, c.section_path, c.content, c.page_no,
                   c.embedding_model, c.embedding_dim, c.embedding, c.embedding_norm,
                   d.title AS doc_title, d.doc_type, d.doc_version, d.brand, d.device_model, d.source
              FROM kb_chunk c
              JOIN kb_document d ON d.id = c.document_id
             WHERE d.status = 2 AND d.enabled = 1 AND d.deleted_at IS NULL
               AND c.block_type IN (1,2)
             <if test="brand != null and brand != ''">
               AND (d.brand IS NULL OR d.brand = #{brand})
             </if>
             <if test="deviceModel != null and deviceModel != ''">
               AND (d.device_model IS NULL OR d.device_model = #{deviceModel})
             </if>
             <if test="docTypes != null and docTypes.size() > 0">
               AND d.doc_type IN
               <foreach collection="docTypes" item="t" open="(" separator="," close=")">#{t}</foreach>
             </if>
             ORDER BY c.document_id ASC, c.chunk_no ASC
             LIMIT #{limit}
            </script>
            """)
    List<KbChunkRow> findSearchCandidates(@Param("brand") String brand,
                                          @Param("deviceModel") String deviceModel,
                                          @Param("docTypes") List<Integer> docTypes,
                                          @Param("limit") int limit);
}
