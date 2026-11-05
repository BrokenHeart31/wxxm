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
                                        result_category, failure_category, error_brief,
                                        conversation_id, requested_mode, routing_mode, fallback_used,
                                        fallback_reason, cloud_authorized, provider_attempts, finish_reason,
                                        usage_estimated, estimated_cost_micros, cost_currency,
                                        price_version, streamed,
                                        attempt_no, parent_request_id, pii_strategy, pii_categories, cloud_safe)
            VALUES (#{log.requestId}, #{log.orderId}, #{log.userId}, #{log.provider}, #{log.model},
                    #{log.modelRevision}, #{log.purpose}, #{log.modelCalled}, #{log.retrievalCandidates},
                    #{log.contextChunks}, #{log.contextChars}, #{log.citationCount},
                    #{log.rejectedCitationCount}, #{log.elapsedMs}, #{log.promptTokens},
                    #{log.completionTokens}, #{log.resultCategory}, #{log.failureCategory},
                    #{log.errorBrief}, #{log.conversationId}, #{log.requestedMode}, #{log.routingMode},
                    #{log.fallbackUsed}, #{log.fallbackReason}, #{log.cloudAuthorized},
                    #{log.providerAttempts}, #{log.finishReason}, #{log.usageEstimated},
                    #{log.estimatedCostMicros}, #{log.costCurrency}, #{log.priceVersion}, #{log.streamed},
                    #{log.attemptNo}, #{log.parentRequestId}, #{log.piiStrategy}, #{log.piiCategories},
                    #{log.cloudSafe})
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

    /**
     * 自某时刻起的云端成本累计（micros）。
     *
     * <p>只有云端调用会写 `estimated_cost_micros`（本地写 NULL），所以这里不需要
     * 再按 provider 名称枚举——那会把"新增一个云端 Provider"变成一次 SQL 改动。
     */
    @Select("""
            SELECT COALESCE(SUM(estimated_cost_micros), 0)
              FROM model_call_log
             WHERE estimated_cost_micros IS NOT NULL
               AND created_at >= #{from}
            """)
    long sumEstimatedCostSince(@Param("from") java.time.LocalDateTime from);

    // ------------------------------------------------------------------
    // 统计聚合（管理页；只读、只出数字，不出 prompt / PII）
    // 口径：estimated_cost_micros IS NOT NULL ⇒ 云端调用（本地写 NULL，见 ADR-0074）
    // ------------------------------------------------------------------

    @Select("""
            SELECT COUNT(*)                                                              AS total_calls,
                   COALESCE(SUM(CASE WHEN model_called = 1 THEN 1 ELSE 0 END), 0)         AS model_calls,
                   COALESCE(SUM(CASE WHEN estimated_cost_micros IS NOT NULL THEN 1 ELSE 0 END), 0) AS cloud_calls,
                   COALESCE(SUM(CASE WHEN failure_category IS NULL
                                      AND result_category <> 'GENERATION_FAILED' THEN 1 ELSE 0 END), 0) AS success_calls,
                   COALESCE(SUM(CASE WHEN fallback_used = 1 THEN 1 ELSE 0 END), 0)        AS fallback_calls,
                   COALESCE(SUM(CASE WHEN streamed = 1 THEN 1 ELSE 0 END), 0)             AS streamed_calls,
                   COALESCE(SUM(CASE WHEN failure_category IN ('MODEL_OFFLINE','MODEL_TIMEOUT','MODEL_NOT_FOUND')
                                      AND estimated_cost_micros IS NULL THEN 1 ELSE 0 END), 0) AS local_failures,
                   COALESCE(AVG(elapsed_ms), 0)                                           AS avg_elapsed_ms,
                   COALESCE(SUM(prompt_tokens), 0)                                        AS prompt_tokens,
                   COALESCE(SUM(completion_tokens), 0)                                    AS completion_tokens,
                   COALESCE(SUM(estimated_cost_micros), 0)                                AS estimated_cost_micros,
                   MAX(cost_currency)                                                     AS cost_currency
              FROM model_call_log
             WHERE created_at >= #{from} AND created_at < #{to}
            """)
    com.wxxm.vo.AssistantStatsSummaryRow summary(@Param("from") java.time.LocalDateTime from,
                                                 @Param("to") java.time.LocalDateTime to);

    /**
     * P95 延迟（最近秩法 / nearest-rank）。
     *
     * <p><b>P5 四轮修正</b>：旧写法 `rn >= CEIL(cnt*0.95)` 会取"最大的 5% 里的最大值"，
     * 结果**恒等于全表最大值**（n=8 时 rn>=8 只剩最大那条，审测因此把 p95 判为失真）。
     * 最近秩法应取**第 ceil(0.95×n) 个**观测值，即 `rn = CEIL(cnt*0.95)`。
     *
     * <p>样本量小时 P95 本就不可靠，服务层会同时返回样本量并给出 `p95Reliable` 标记，
     * 不为了数字好看改口径。
     */
    @Select("""
            SELECT MAX(elapsed_ms) FROM (
              SELECT elapsed_ms,
                     ROW_NUMBER() OVER (ORDER BY elapsed_ms) AS rn,
                     COUNT(*) OVER () AS cnt
                FROM model_call_log
               WHERE created_at >= #{from} AND created_at < #{to}
            ) t WHERE rn = CEIL(cnt * 0.95)
            """)
    Long p95ElapsedMs(@Param("from") java.time.LocalDateTime from,
                      @Param("to") java.time.LocalDateTime to);

    @Select("""
            SELECT DATE(created_at) AS stat_date,
                   COUNT(*) AS total_calls,
                   COALESCE(SUM(CASE WHEN estimated_cost_micros IS NOT NULL THEN 1 ELSE 0 END), 0) AS cloud_calls,
                   COALESCE(SUM(CASE WHEN failure_category IS NOT NULL THEN 1 ELSE 0 END), 0) AS failed_calls,
                   COALESCE(AVG(elapsed_ms), 0) AS avg_elapsed_ms,
                   COALESCE(SUM(estimated_cost_micros), 0) AS estimated_cost_micros
              FROM model_call_log
             WHERE created_at >= #{from} AND created_at < #{to}
             GROUP BY DATE(created_at)
             ORDER BY stat_date
            """)
    java.util.List<com.wxxm.vo.AssistantStatsDailyRow> byDay(@Param("from") java.time.LocalDateTime from,
                                                             @Param("to") java.time.LocalDateTime to);

    @Select("""
            SELECT provider, model, COUNT(*) AS calls,
                   COALESCE(SUM(CASE WHEN failure_category IS NOT NULL THEN 1 ELSE 0 END), 0) AS failed_calls,
                   COALESCE(AVG(elapsed_ms), 0) AS avg_elapsed_ms,
                   COALESCE(SUM(prompt_tokens), 0) AS prompt_tokens,
                   COALESCE(SUM(completion_tokens), 0) AS completion_tokens,
                   COALESCE(SUM(estimated_cost_micros), 0) AS estimated_cost_micros
              FROM model_call_log
             WHERE created_at >= #{from} AND created_at < #{to}
             GROUP BY provider, model
             ORDER BY calls DESC, provider, model
            """)
    java.util.List<com.wxxm.vo.AssistantStatsModelRow> byModel(@Param("from") java.time.LocalDateTime from,
                                                                @Param("to") java.time.LocalDateTime to);
}
