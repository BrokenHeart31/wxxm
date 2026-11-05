package com.wxxm.mapper;

import com.wxxm.entity.AssistantAdoption;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * `assistant_adoption` 访问（`V14` / `ADR-0075`）。
 *
 * <p>幂等口径：`uk_aa_source(message_id, suggestion_kind, suggestion_index)`。
 * 重复采纳 → 唯一键冲突 → 服务层读回既有行（**不报错、不新增**）。
 */
@Mapper
public interface AssistantAdoptionMapper {

    @Insert("""
            INSERT INTO assistant_adoption (order_id, conversation_id, message_id, suggestion_kind,
                                            suggestion_index, suggestion_text, draft_text, refs, chunk_ids,
                                            provider, model, request_id, status, adopted_by,
                                            created_by, updated_by)
            VALUES (#{a.orderId}, #{a.conversationId}, #{a.messageId}, #{a.suggestionKind},
                    #{a.suggestionIndex}, #{a.suggestionText}, #{a.draftText}, #{a.refs}, #{a.chunkIds},
                    #{a.provider}, #{a.model}, #{a.requestId}, 1, #{a.adoptedBy},
                    #{a.createdBy}, #{a.createdBy})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "a.id", keyColumn = "id")
    int insert(@Param("a") AssistantAdoption adoption);

    @Select("""
            SELECT id, order_id, conversation_id, message_id, suggestion_kind, suggestion_index,
                   suggestion_text, draft_text, refs, chunk_ids, provider, model, request_id,
                   status, adopted_by, adopted_at, applied_revision_id, applied_at,
                   deleted_at, created_by, created_at, updated_by, updated_at
              FROM assistant_adoption
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    AssistantAdoption findById(@Param("id") long id);

    @Select("""
            SELECT id, order_id, conversation_id, message_id, suggestion_kind, suggestion_index,
                   suggestion_text, draft_text, refs, chunk_ids, provider, model, request_id,
                   status, adopted_by, adopted_at, applied_revision_id, applied_at,
                   deleted_at, created_by, created_at, updated_by, updated_at
              FROM assistant_adoption
             WHERE message_id = #{messageId} AND suggestion_kind = #{kind}
               AND suggestion_index = #{index} AND deleted_at IS NULL
            """)
    AssistantAdoption findBySource(@Param("messageId") long messageId, @Param("kind") int kind,
                                   @Param("index") int index);

    @Select("""
            SELECT id, order_id, conversation_id, message_id, suggestion_kind, suggestion_index,
                   suggestion_text, draft_text, refs, chunk_ids, provider, model, request_id,
                   status, adopted_by, adopted_at, applied_revision_id, applied_at,
                   deleted_at, created_by, created_at, updated_by, updated_at
              FROM assistant_adoption
             WHERE order_id = #{orderId} AND deleted_at IS NULL
             ORDER BY id DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<AssistantAdoption> findPageByOrder(@Param("orderId") long orderId,
                                            @Param("offset") long offset, @Param("limit") int limit);

    @Select("""
            SELECT COUNT(*) FROM assistant_adoption WHERE order_id = #{orderId} AND deleted_at IS NULL
            """)
    long countByOrder(@Param("orderId") long orderId);

    /** 编辑草稿：仅草稿态可改（已用于诊断的草稿不可再改，避免"证据漂移"）。 */
    @Update("""
            UPDATE assistant_adoption
               SET draft_text = #{draftText}, updated_by = #{updatedBy}
             WHERE id = #{id} AND status = 1 AND deleted_at IS NULL
            """)
    int updateDraft(@Param("id") long id, @Param("draftText") String draftText,
                    @Param("updatedBy") String updatedBy);

    /** 回填"已用于诊断"：仅草稿态可回填（重复回填返回 0，由服务层判为重复操作）。 */
    @Update("""
            UPDATE assistant_adoption
               SET status = 2, applied_revision_id = #{revisionId}, applied_at = NOW(3),
                   updated_by = #{updatedBy}
             WHERE id = #{id} AND status = 1 AND deleted_at IS NULL
            """)
    int markApplied(@Param("id") long id, @Param("revisionId") long revisionId,
                    @Param("updatedBy") String updatedBy);
}
