package com.wxxm.service.knowledge.retrieval;

import com.wxxm.config.KnowledgeProperties;
import com.wxxm.mapper.KbChunkMapper;
import com.wxxm.service.knowledge.embed.EmbeddingException;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.embed.EmbeddingVector;
import com.wxxm.vo.KbChunkRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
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
 * <p><b>P4 四轮重写候选生成</b>（审测 `P1-01`）：原实现 `ORDER BY document_id, chunk_no LIMIT 2000`
 * 在 5 万块时只覆盖前 40 篇文档，96% 的知识永远进不了候选集，且"谁被覆盖"取决于导入顺序。
 * 现在改成**按主键游标流式扫描全部可见块**：
 * <ol>
 *   <li>每批 {@code batchSize} 行（默认 500），只保留统计量（id / 余弦 / 长度 / 查询词频），
 *       正文与向量用完即弃——内存与"批次大小"成正比，与语料总量无关；</li>
 *   <li>扫描结束后用**全量 df** 算 BM25，因此 IDF 是语料级而不是"候选集内"的；</li>
 *   <li>两路各自排名后做 RRF，再按门控过滤、取 Top-K，最后按 id 回表取正文。</li>
 * </ol>
 *
 * <p><b>为什么不做"提高 LIMIT"</b>：那只是把悬崖推后。这里没有"前 N 条"的概念，
 * 只有"最多扫描多少条"的安全阀（{@code maxScanChunks}）。触发安全阀时响应里
 * {@code truncated=true} 并打 WARN——**截断必须是可见事件，不能是静默行为**。
 *
 * <p>阈值：`cos >= minSimilarity` **或** `coverage >= minCoverage` 才算命中；
 * 都不满足时返回空结果且 `matched=false`——"没搜到"与"检索失败"是两件事。
 */
@Component
public class KnowledgeRetriever {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeRetriever.class);

    private static final double K1 = 1.2;
    private static final double B = 0.75;
    /** 初始数组容量（按需倍增）。 */
    private static final int INITIAL_CAPACITY = 4096;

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
     * @param brand       品牌过滤（可空；内部做规范化）
     * @param deviceModel 型号过滤（可空；内部做规范化）
     * @param docTypes    文档类型过滤（可空）
     * @param topK        返回条数（1~maxTopK）
     * @return 命中、扫描量与是否触发安全阀
     * @throws com.wxxm.common.exception.KnowledgeIndexUnavailableException embedding 不可用
     */
    public Outcome search(String query, String brand, String deviceModel, List<Integer> docTypes, int topK) {
        KnowledgeProperties.Retrieval cfg = properties.getRetrieval();
        String brandNorm = DeviceModelNormalizer.normalize(brand);
        String modelNorm = DeviceModelNormalizer.normalize(deviceModel);
        String modelId = embeddingProvider.modelId();
        int dimension = embeddingProvider.dimension();

        // 查询向量**懒加载**：库里一条可见片段都没有时不应该白花一次模型推理
        float[] queryVector = null;
        double queryNorm = 0;
        long[] queryKeys = KnowledgeTokenizer.distinctKeys(query);
        KeyIndex keyIndex = new KeyIndex(queryKeys);

        Accumulator acc = new Accumulator(keyIndex.size(), cfg.getMaxScanChunks());
        long afterId = 0L;
        int batchSize = Math.max(50, cfg.getBatchSize());
        boolean truncated = false;
        while (true) {
            List<KbChunkRow> batch = chunkMapper.findCandidateBatch(brandNorm, modelNorm, docTypes, modelId,
                    dimension, afterId, batchSize);
            if (batch.isEmpty()) {
                break;
            }
            if (queryVector == null) {
                try {
                    queryVector = embeddingProvider.embed(query);
                } catch (EmbeddingException ex) {
                    throw new com.wxxm.common.exception.KnowledgeIndexUnavailableException(
                            "检索所需的 embedding 服务不可用：" + ex.getMessage());
                }
                queryNorm = EmbeddingVector.norm(queryVector);
            }
            for (KbChunkRow row : batch) {
                acc.accept(row, queryVector, queryNorm, dimension, keyIndex);
                afterId = row.chunkId;
            }
            if (batch.size() < batchSize) {
                // 取到不满一批 = 已经扫到末尾，没有剩余数据
                break;
            }
            if (acc.size >= cfg.getMaxScanChunks()) {
                // 上一批是满的，说明后面还有数据 —— 这才是真正的"被安全阀截断"
                truncated = true;
                break;
            }
        }

        if (truncated) {
            log.warn("知识检索触发安全阀：已扫描 {} 块（maxScanChunks={}），结果可能不完整。"
                            + "如果这是常态，说明知识库规模已超出 R1 架构的适用范围，需要评估向量索引。",
                    acc.size, cfg.getMaxScanChunks());
        }
        if (acc.size == 0) {
            return new Outcome(List.of(), 0, false);
        }

        acc.finish();
        int[] vectorOrder = acc.orderByCosine();
        int[] lexicalOrder = acc.orderByBm25();

        float[] fused = new float[acc.size];
        int rrfK = cfg.getRrfK();
        for (int i = 0; i < vectorOrder.length; i++) {
            fused[vectorOrder[i]] += 1.0f / (rrfK + i + 1);
        }
        for (int i = 0; i < lexicalOrder.length; i++) {
            fused[lexicalOrder[i]] += 1.0f / (rrfK + i + 1);
        }

        int[] selected = acc.selectMatched(fused, cfg.getMinSimilarity(), cfg.getMinCoverage(), topK);
        List<Long> ids = new ArrayList<>(selected.length);
        for (int index : selected) {
            ids.add(acc.ids[index]);
        }
        if (ids.isEmpty()) {
            return new Outcome(List.of(), acc.size, truncated);
        }
        Map<Long, KbChunkRow> rows = new HashMap<>(ids.size() * 2);
        for (KbChunkRow row : chunkMapper.findRowsByIds(ids)) {
            rows.put(row.chunkId, row);
        }
        List<Scored> hits = new ArrayList<>(selected.length);
        for (int index : selected) {
            KbChunkRow row = rows.get(acc.ids[index]);
            if (row == null) {
                continue;
            }
            hits.add(new Scored(row, acc.cosine[index], acc.normalizedLexical[index], acc.coverage[index],
                    fused[index]));
        }
        return new Outcome(hits, acc.size, truncated);
    }

    /**
     * 查询词的键索引：把 64 位词元键映射到"第几个查询词"，用于逐块统计 tf。
     *
     * <p>开放寻址小表：查询词一般 &lt; 30 个，一次查找最多两三次探测。
     * 这样每个块只需 O(词元数) 次探测，不分配任何对象（旧实现每块都会建 HashMap 与大量 String）。
     */
    private static final class KeyIndex {
        private final long[] keys;
        private final int[] slots;
        private final int mask;
        private final int size;

        KeyIndex(long[] queryKeys) {
            int capacity = Integer.highestOneBit(Math.max(4, queryKeys.length * 2 - 1)) * 2;
            this.keys = new long[capacity];
            this.slots = new int[capacity];
            this.mask = capacity - 1;
            java.util.Arrays.fill(slots, -1);
            int assigned = 0;
            for (long key : queryKeys) {
                int slot = index(key, true);
                if (slot >= 0 && slots[slot] < 0) {
                    keys[slot] = key;
                    slots[slot] = assigned++;
                }
            }
            this.size = assigned;
        }

        int size() {
            return size;
        }

        /** 查找；{@code insert=true} 时返回可写入的空槽（用于构建）。 */
        int index(long key, boolean insert) {
            int slot = (int) (key ^ (key >>> 32)) & mask;
            for (int probe = 0; probe <= mask; probe++) {
                int at = (slot + probe) & mask;
                if (slots[at] < 0) {
                    return insert ? at : -1;
                }
                if (keys[at] == key) {
                    return at;
                }
            }
            return -1;
        }
    }

    /**
     * 流式累加器：只保留统计量，不保留行。
     *
     * <p>内存 = N × (8B id + 4B cos + 4B len + 4B×Q tf + 4B fused)，
     * 5 万块、20 个查询词约 5 MB；旧实现每次检索分配 190 MiB 且只覆盖 2000 块。
     */
    private static final class Accumulator {
        long[] ids = new long[INITIAL_CAPACITY];
        float[] cosine = new float[INITIAL_CAPACITY];
        int[] length = new int[INITIAL_CAPACITY];
        int[] tf;
        float[] normalizedLexical;
        float[] coverage;
        float[] bm25;
        int size;
        final int querySize;
        final int maxScan;
        double totalIdf;

        Accumulator(int querySize, int maxScan) {
            this.querySize = querySize;
            this.maxScan = maxScan;
            this.tf = new int[INITIAL_CAPACITY * Math.max(1, querySize)];
        }

        void accept(KbChunkRow row, float[] queryVector, double queryNorm, int dimension, KeyIndex keyIndex) {
            ensure(size + 1);
            ids[size] = row.chunkId;
            cosine[size] = (float) cosineOf(row, queryVector, queryNorm, dimension);
            int tokens = KnowledgeTokenizer.forEachKey(row.content, key -> {
                int slot = keyIndex.index(key, false);
                if (slot >= 0) {
                    tf[size * querySize + keyIndex.slots[slot]]++;
                }
            });
            length[size] = tokens;
            size++;
        }

        private void ensure(int needed) {
            if (needed <= ids.length) {
                return;
            }
            int capacity = Math.max(needed, ids.length * 2);
            ids = java.util.Arrays.copyOf(ids, capacity);
            cosine = java.util.Arrays.copyOf(cosine, capacity);
            length = java.util.Arrays.copyOf(length, capacity);
            tf = java.util.Arrays.copyOf(tf, capacity * Math.max(1, querySize));
        }

        /** 全量 df → idf → BM25 / 覆盖率 / 归一化词法分。 */
        void finish() {
            int n = size;
            long totalLength = 0;
            for (int i = 0; i < n; i++) {
                totalLength += length[i];
            }
            double avgLength = Math.max(1.0, (double) totalLength / Math.max(1, n));
            double[] idf = new double[querySize];
            totalIdf = 0;
            for (int q = 0; q < querySize; q++) {
                int df = 0;
                for (int i = 0; i < n; i++) {
                    if (tf[i * querySize + q] > 0) {
                        df++;
                    }
                }
                idf[q] = Math.log(1 + (n - df + 0.5) / (df + 0.5));
                totalIdf += idf[q];
            }
            bm25 = new float[n];
            coverage = new float[n];
            double maxScore = 0;
            for (int i = 0; i < n; i++) {
                double score = 0;
                double matchedIdf = 0;
                double norm = K1 * (1 - B + B * length[i] / avgLength);
                for (int q = 0; q < querySize; q++) {
                    int frequency = tf[i * querySize + q];
                    if (frequency == 0) {
                        continue;
                    }
                    matchedIdf += idf[q];
                    score += idf[q] * (frequency * (K1 + 1)) / (frequency + norm);
                }
                bm25[i] = (float) score;
                coverage[i] = totalIdf > 0 ? (float) (matchedIdf / totalIdf) : 0f;
                if (score > maxScore) {
                    maxScore = score;
                }
            }
            normalizedLexical = new float[n];
            if (maxScore > 0) {
                for (int i = 0; i < n; i++) {
                    normalizedLexical[i] = (float) (bm25[i] / maxScore);
                }
            }
        }

        /** 向量通道排名（只保留余弦 > 0 的，与旧实现一致）。 */
        int[] orderByCosine() {
            return orderDescending(cosine, true);
        }

        /** 词法通道排名（只保留 BM25 > 0 的）。 */
        int[] orderByBm25() {
            return orderDescending(bm25, true);
        }

        private int[] orderDescending(float[] values, boolean positiveOnly) {
            int count = 0;
            for (int i = 0; i < size; i++) {
                if (values[i] > 0) {
                    count++;
                }
            }
            int[] order = new int[count];
            int at = 0;
            for (int i = 0; i < size; i++) {
                if (values[i] > 0) {
                    order[at++] = i;
                }
            }
            sortDescending(order, values);
            return order;
        }

        /** 命中筛选：门控 + 按融合分取 Top-K，返回下标（已排序）。 */
        int[] selectMatched(float[] fused, double minSimilarity, double minCoverage, int topK) {
            int count = 0;
            for (int i = 0; i < size; i++) {
                if (cosine[i] >= minSimilarity || coverage[i] >= minCoverage) {
                    count++;
                }
            }
            if (count == 0) {
                return new int[0];
            }
            int[] matched = new int[count];
            float[] score = new float[count];
            int at = 0;
            for (int i = 0; i < size; i++) {
                if (cosine[i] >= minSimilarity || coverage[i] >= minCoverage) {
                    matched[at] = i;
                    score[at] = fused[i];
                    at++;
                }
            }
            // 排序用的下标必须是 score 的局部下标（0..count-1），不能直接拿累计器的绝对下标：
            // 绝对下标最大可到 size-1，而 score 只有 count 个元素（有未命中的块被过滤掉）。
            int[] local = new int[count];
            for (int i = 0; i < count; i++) {
                local[i] = i;
            }
            sortDescending(local, score);
            int keep = Math.min(topK, count);
            int[] result = new int[keep];
            for (int i = 0; i < keep; i++) {
                result[i] = matched[local[i]];
            }
            return result;
        }

        private static void sortDescending(int[] order, float[] values) {
            // 三路快排的简化版：Top-K 场景下先按中位数划分，避免全量比较排序的常数开销
            quickSort(order, values, 0, order.length - 1);
        }

        private static void quickSort(int[] order, float[] values, int low, int high) {
            while (low < high) {
                if (high - low < 12) {
                    for (int i = low + 1; i <= high; i++) {
                        int current = order[i];
                        float score = values[current];
                        int j = i - 1;
                        while (j >= low && values[order[j]] < score) {
                            order[j + 1] = order[j];
                            j--;
                        }
                        order[j + 1] = current;
                    }
                    return;
                }
                int mid = (low + high) >>> 1;
                float pivot = values[order[mid]];
                int i = low;
                int j = high;
                while (i <= j) {
                    while (values[order[i]] > pivot) {
                        i++;
                    }
                    while (values[order[j]] < pivot) {
                        j--;
                    }
                    if (i <= j) {
                        int tmp = order[i];
                        order[i] = order[j];
                        order[j] = tmp;
                        i++;
                        j--;
                    }
                }
                if (j - low < high - i) {
                    quickSort(order, values, low, j);
                    low = i;
                } else {
                    quickSort(order, values, i, high);
                    high = j;
                }
            }
        }

        /** 直接从 float32 小端 BLOB 算余弦，避免每行 decode 出一个 float[1024]。 */
        private static double cosineOf(KbChunkRow row, float[] queryVector, double queryNorm, int dimension) {
            byte[] bytes = row.embedding;
            if (bytes == null || bytes.length != dimension * Float.BYTES) {
                return 0;
            }
            if (row.embeddingDim == null || row.embeddingDim != dimension) {
                return 0;
            }
            double normB = row.embeddingNorm == null ? 0 : row.embeddingNorm;
            if (queryNorm <= 0 || normB <= 0) {
                return 0;
            }
            double dot = 0;
            int offset = 0;
            for (int i = 0; i < dimension; i++, offset += 4) {
                int bits = (bytes[offset] & 0xFF)
                        | ((bytes[offset + 1] & 0xFF) << 8)
                        | ((bytes[offset + 2] & 0xFF) << 16)
                        | ((bytes[offset + 3] & 0xFF) << 24);
                dot += (double) queryVector[i] * Float.intBitsToFloat(bits);
            }
            double value = dot / (queryNorm * normB);
            // 坏向量（NaN/Inf）必须被当成"没有向量通道得分"，否则一条脏数据就能让整次检索的
            // 排序键变成 Infinity，响应里出现 -9.2e14 这种数字（本轮实测踩到过）。
            return Double.isFinite(value) ? value : 0;
        }
    }

    /**
     * 检索结果。
     *
     * @param hits      命中（已排序）
     * @param scanned   本次实际扫描并打分的可见片段数（候选量）
     * @param truncated 是否因安全阀提前结束（true = 结果可能不完整，必须让调用方看到）
     */
    public record Outcome(List<Scored> hits, int scanned, boolean truncated) {
    }

    /** 单条打分中间态。 */
    public static final class Scored {
        public final KbChunkRow row;
        public final double similarity;
        public final double lexical;
        /** IDF 加权查询覆盖率（门控用；不对外暴露阈值语义，但会随命中返回）。 */
        public final double coverage;
        public final double fused;

        Scored(KbChunkRow row, double similarity, double lexical, double coverage, double fused) {
            this.row = row;
            this.similarity = similarity;
            this.lexical = lexical;
            this.coverage = coverage;
            this.fused = fused;
        }
    }
}
