package com.wxxm.mapper;

import com.wxxm.entity.ModelCallLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * `model_call_log` 访问（`V13` / `T-P503`）。
 *
 * <p><b>只插入与查询</b>：调用日志没有更新语义——改一行历史日志等于篡改审计。
 */
@Mapper
public interface ModelCallLogMapper {

    @Insert("""
            INSERT INTO model_call_log (request_id, order_id, user_id, provider, model, model_revision,
                                        purpose, model_called, retrieval_candidates, context_chunks,
                                        context_chars, citation_count, rejected_citation_count,
                                        elapsed_ms, prompt_tokens, completion_tokens,
                                        result_category, failure_category, error_brief)
            VALUES (#{log.requestId}, #{log.orderId}, #{log.userId}, #{log.provider}, #{log.model},
                    #{log.modelRevision}, #{log.purpose}, #{log.modelCalled}, #{log.retrievalCandidates},
                    #{log.contextChunks}, #{log.contextChars}, #{log.citationCount},
                    #{log.rejectedCitationCount}, #{log.elapsedMs}, #{log.promptTokens},
                    #{log.completionTokens}, #{log.resultCategory}, #{log.failureCategory},
                    #{log.errorBrief})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "log.id", keyColumn = "id")
    int insert(@Param("log") ModelCallLog log);

    /** 按工单取最近若干行（界面上"本次分析"的溯源入口；只暴露计数，不暴露内容）。 */
    @Select("""
            SELECT id, request_id, order_id, user_id, provider, model, model_revision, purpose,
                   model_called, retrieval_candidates, context_chunks, context_chars,
                   citation_count, rejected_citation_count, elapsed_ms, prompt_tokens,
                   completion_tokens, result_category, failure_category, error_brief, created_at
              FROM model_call_log
             WHERE order_id = #{orderId}
             ORDER BY id DESC
             LIMIT #{limit}
            """)
    java.util.List<ModelCallLog> findRecentByOrder(@Param("orderId") long orderId, @Param("limit") int limit);
}
