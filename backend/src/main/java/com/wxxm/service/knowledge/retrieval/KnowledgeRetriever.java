package com.wxxm.service.knowledge.retrieval;

import com.wxxm.config.KnowledgeProperties;
import com.wxxm.mapper.KbChunkMapper;
import com.wxxm.service.knowledge.embed.EmbeddingException;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.embed.EmbeddingVector;
import com.wxxm.vo.KbChunkRow;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 语义检索（`T-P403`）：**向量 + BM25 双路召回，RRF 融合**。
 *
 * <p>为什么不是"纯向量"：
 * <ul>
 *   <li>维修场景的查询常带精确标识（`E3`、`A2337`、`IPX8`），BM25 对这类词更稳；</li>
 *   <li>向量通道能覆盖同义表述（"花屏"≈"显示异常"），BM25 覆盖不了；</li>
 *   <li>RRF 只用**排名**融合，不需要把余弦与 BM25 这两个量纲不同的分数校准到同一区间——
 *       这是它比"加权求和"更不容易被数据分布带偏的原因。</li>
 * </ul>
 *
 * <p>阈值：`similarity >= minSimilarity` **或** `coverage >= minCoverage` 才算命中；
 * 都不满足时返回空结果且 `matched=false`——"没搜到"与"检索失败"是两件事。
 *
 * <p>为什么门控不看归一化词法分数：它按"本轮最高分"归一，最高分恒为 1.0，
 * 只共享了"怎么/处理"这类高频词的块也能拿满分，因此它只能用于**排序**，
 * 不能用来判断"像不像"。绝对量是 IDF 加权覆盖率（见 {@link #bm25}）。
 *
 * <p>可见性：候选由 `KbChunkMapper#findSearchCandidates` 过滤（文档已索引、启用、未删除；
 * 品牌/型号精确匹配**或**通用文档）。已停用文档的 chunk **不会**进入候选。
 */
@Component
public class KnowledgeRetriever {

    private static final double K1 = 1.2;
    private static final double B = 0.75;

    private final KbChunkMapper chunkMapper;
    private final EmbeddingProvider embeddingProvider;
    private final KnowledgeProperties properties;

    public KnowledgeRetriever(KbChunkMapper chunkMapper, EmbeddingProvider embeddingProvider,
                              KnowledgeProperties properties) {
        this.chunkMapper = chunkMapper;
        this.embeddingProvider = embeddingProvider;
        this.properties = properties;
    }

    /**
     * 检索。
     *
     * @param query       问题（非空）
     * @param brand       品牌过滤（可空）
     * @param deviceModel 型号过滤（可空）
     * @param docTypes    文档类型过滤（可空）
     * @param topK        返回条数（1~maxTopK）
     * @return 命中与候选统计
     * @throws com.wxxm.common.exception.KnowledgeIndexUnavailableException embedding 不可用
     */
    public Outcome search(String query, String brand, String deviceModel, List<Integer> docTypes, int topK) {
        KnowledgeProperties.Retrieval cfg = properties.getRetrieval();
        int limit = Math.max(100, cfg.getCandidateLimit());
        // 模型/维度作为**检索条件**下发：候选集在 SQL 层就只含单一模型的向量（ADR-0071）
        String modelId = embeddingProvider.modelId();
        int dimension = embeddingProvider.dimension();
        List<KbChunkRow> candidates = chunkMapper.findSearchCandidates(brand, deviceModel, docTypes,
                modelId, dimension, limit);
        if (candidates.isEmpty()) {
            return new Outcome(List.of(), 0);
        }
        float[] queryVector;
        try {
            queryVector = embeddingProvider.embed(query);
        } catch (EmbeddingException ex) {
            throw new com.wxxm.common.exception.KnowledgeIndexUnavailableException(
                    "检索所需的 embedding 服务不可用：" + ex.getMessage());
        }
        double queryNorm = EmbeddingVector.norm(queryVector);

        Lexical lexical = bm25(query, candidates);
        double maxLexical = lexical.scores.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        Map<Long, Double> cosine = cosine(queryVector, queryNorm, candidates);

        List<Scored> scored = new ArrayList<>(candidates.size());
        for (KbChunkRow row : candidates) {
            double cos = cosine.getOrDefault(row.chunkId, 0.0);
            double rawLexical = lexical.scores.getOrDefault(row.chunkId, 0.0);
            double normalizedLexical = maxLexical <= 0 ? 0 : rawLexical / maxLexical;
            // 覆盖率是**绝对量**：查询里有多少（按 IDF 加权）真在这个块里出现过。
            // 归一化词法分数永远是"本轮最高=1.0"，无法用来判断"到底像不像"，覆盖率可以。
            double coverage = lexical.coverage.getOrDefault(row.chunkId, 0.0);
            scored.add(new Scored(row, cos, normalizedLexical, coverage));
        }
        // RRF：分别按两路得分排名，再按 1/(k+rank) 求和
        List<Scored> byVector = scored.stream()
                .filter(s -> s.similarity > 0)
                .sorted(Comparator.comparingDouble((Scored s) -> s.similarity).reversed())
                .toList();
        List<Scored> byLexical = scored.stream()
                .filter(s -> s.lexical > 0)
                .sorted(Comparator.comparingDouble((Scored s) -> s.lexical).reversed())
                .toList();
        Map<Long, Double> fused = new HashMap<>();
        applyRanks(byVector, cfg.getRrfK(), fused);
        applyRanks(byLexical, cfg.getRrfK(), fused);

        List<Scored> matched = scored.stream()
                .filter(s -> s.similarity >= cfg.getMinSimilarity()
                        || s.coverage >= cfg.getMinCoverage())
                .peek(s -> s.fused = fused.getOrDefault(s.row.chunkId, 0.0))
                .sorted(Comparator.comparingDouble((Scored s) -> s.fused).reversed())
                .limit(topK)
                .toList();
        return new Outcome(matched, candidates.size());
    }

    private static void applyRanks(List<Scored> ranked, int k, Map<Long, Double> fused) {
        for (int i = 0; i < ranked.size(); i++) {
            int rank = i + 1;
            fused.merge(ranked.get(i).row.chunkId, 1.0 / (k + rank), Double::sum);
        }
    }

    /**
     * BM25（k1=1.2 / b=0.75）+ **IDF 加权查询覆盖率**。
     *
     * <p>语料 = 本次候选集，适合"先过滤后打分"的小规模检索。
     *
     * <p>为什么要额外算覆盖率：`score / max(score)` 这种归一化让"本轮最高分"恒等于 1.0，
     * 于是一个只共享了"怎么/处理"这类高频词的块也能拿到 1.0，`minLexical` 形同虚设。
     * 覆盖率回答的是另一个问题——"查询里的实词有多少真的出现在这个块里"，
     * 它与候选集无关，可以作为绝对门限（P4 二轮用评测集实测出来的）。
     */
    private static Lexical bm25(String query, List<KbChunkRow> candidates) {
        List<String> queryTokens = KnowledgeTokenizer.tokenize(query);
        Map<Long, Double> scores = new HashMap<>();
        Map<Long, Double> coverage = new HashMap<>();
        if (queryTokens.isEmpty()) {
            return new Lexical(scores, coverage);
        }
        int n = candidates.size();
        Map<Long, List<String>> docs = new HashMap<>(n);
        Map<String, Integer> df = new HashMap<>();
        double totalLength = 0;
        for (KbChunkRow row : candidates) {
            List<String> tokens = KnowledgeTokenizer.tokenize(row.content);
            docs.put(row.chunkId, tokens);
            totalLength += tokens.size();
            for (String token : new java.util.HashSet<>(tokens)) {
                df.merge(token, 1, Integer::sum);
            }
        }
        double avgLength = totalLength / Math.max(1, n);
        java.util.Set<String> distinctQuery = new java.util.LinkedHashSet<>(queryTokens);
        Map<String, Double> queryIdf = new HashMap<>();
        double totalIdf = 0;
        for (String token : distinctQuery) {
            int docFrequency = df.getOrDefault(token, 0);
            double idf = Math.log(1 + (n - docFrequency + 0.5) / (docFrequency + 0.5));
            queryIdf.put(token, idf);
            totalIdf += idf;
        }
        for (KbChunkRow row : candidates) {
            List<String> tokens = docs.get(row.chunkId);
            if (tokens.isEmpty()) {
                continue;
            }
            Map<String, Integer> tf = new HashMap<>();
            for (String token : tokens) {
                tf.merge(token, 1, Integer::sum);
            }
            double score = 0;
            double matchedIdf = 0;
            for (String token : distinctQuery) {
                Integer frequency = tf.get(token);
                if (frequency == null) {
                    continue;
                }
                double idf = queryIdf.get(token);
                matchedIdf += idf;
                score += idf * (frequency * (K1 + 1))
                        / (frequency + K1 * (1 - B + B * tokens.size() / avgLength));
            }
            if (totalIdf > 0) {
                coverage.put(row.chunkId, matchedIdf / totalIdf);
            }
            if (score > 0) {
                scores.put(row.chunkId, score);
            }
        }
        return new Lexical(scores, coverage);
    }

    /**
     * 词法通道结果。
     *
     * @param scores   BM25 原始分
     * @param coverage IDF 加权查询覆盖率（0~1，与候选集无关）
     */
    private record Lexical(Map<Long, Double> scores, Map<Long, Double> coverage) {
    }

    /** 余弦：只比较与当前模型/维度一致的向量；不一致的块视为"没有向量通道得分"。 */
    private Map<Long, Double> cosine(float[] queryVector, double queryNorm, List<KbChunkRow> candidates) {
        Map<Long, Double> scores = new HashMap<>();
        for (KbChunkRow row : candidates) {
            if (row.embedding == null || row.embeddingDim == null || row.embeddingNorm == null) {
                continue;
            }
            if (!embeddingProvider.modelId().equals(row.embeddingModel)
                    || row.embeddingDim != embeddingProvider.dimension()
                    || row.embedding.length != row.embeddingDim * Float.BYTES) {
                continue;
            }
            float[] vector = EmbeddingVector.decode(row.embedding, row.embeddingDim);
            double value = EmbeddingVector.cosine(queryVector, queryNorm, vector, row.embeddingNorm);
            if (value > 0) {
                scores.put(row.chunkId, value);
            }
        }
        return scores;
    }

    /**
     * 检索结果。
     *
     * @param hits       命中（已排序）
     * @param candidates 参与打分的候选数
     */
    public record Outcome(List<Scored> hits, int candidates) {
    }

    /** 单条打分中间态。 */
    public static final class Scored {
        public final KbChunkRow row;
        public final double similarity;
        public final double lexical;
        /** IDF 加权查询覆盖率（门控用；不对外暴露，避免把内部阈值语义写进契约）。 */
        public final double coverage;
        public double fused;

        Scored(KbChunkRow row, double similarity, double lexical, double coverage) {
            this.row = row;
            this.similarity = similarity;
            this.lexical = lexical;
            this.coverage = coverage;
        }
    }
}
