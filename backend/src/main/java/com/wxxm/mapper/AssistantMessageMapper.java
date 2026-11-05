package com.wxxm.mapper;

import com.wxxm.entity.AssistantMessage;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * `assistant_message` 访问（`V14` / `ADR-0075`）。
 *
 * <p>序号分配：`MAX(sequence)+1` 后插入；并发撞 `uk_am_conv_seq` 由服务层重试一次
 * （与 `diagnosis_revision` 的 `uk_dr_order_rev` 同款手法）——唯一约束是最终保证，
 * 应用层重试只是把"偶发冲突"变成"用户无感"。
 */
@Mapper
public interface AssistantMessageMapper {

    @Insert("""
            INSERT INTO assistant_message (conversation_id, sequence, role, content, answer_type,
                                           provider, model, request_id, answer_json, citation_count, created_by)
            VALUES (#{m.conversationId}, #{m.sequence}, #{m.role}, #{m.content}, #{m.answerType},
                    #{m.provider}, #{m.model}, #{m.requestId}, #{m.answerJson}, #{m.citationCount},
                    #{m.createdBy})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "m.id", keyColumn = "id")
    int insert(@Param("m") AssistantMessage message);

    @Select("""
            SELECT id, conversation_id, sequence, role, content, answer_type, provider, model,
                   request_id, answer_json, citation_count, deleted_at, created_by, created_at
              FROM assistant_message
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    AssistantMessage findById(@Param("id") long id);

    @Select("""
            SELECT COALESCE(MAX(sequence), 0) FROM assistant_message WHERE conversation_id = #{conversationId}
            """)
    int findMaxSequence(@Param("conversationId") long conversationId);

    /** 最新一页（按 sequence 倒序取，服务层再反转成正序展示）。 */
    @Select("""
            SELECT id, conversation_id, sequence, role, content, answer_type, provider, model,
                   request_id, answer_json, citation_count, deleted_at, created_by, created_at
              FROM assistant_message
             WHERE conversation_id = #{conversationId} AND deleted_at IS NULL
             ORDER BY sequence DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<AssistantMessage> findPageDesc(@Param("conversationId") long conversationId,
                                        @Param("offset") long offset, @Param("limit") int limit);

    @Select("""
            SELECT COUNT(*) FROM assistant_message
             WHERE conversation_id = #{conversationId} AND deleted_at IS NULL
            """)
    long countByConversation(@Param("conversationId") long conversationId);

    /** 最近 N 条（升序返回，供多轮上下文组装）。 */
    @Select("""
            SELECT * FROM (
              SELECT id, conversation_id, sequence, role, content, answer_type, provider, model,
                     request_id, answer_json, citation_count, deleted_at, created_by, created_at
                FROM assistant_message
               WHERE conversation_id = #{conversationId} AND deleted_at IS NULL
               ORDER BY sequence DESC
               LIMIT #{limit}
            ) t ORDER BY t.sequence ASC
            """)
    List<AssistantMessage> findRecent(@Param("conversationId") long conversationId,
                                      @Param("limit") int limit);
}
