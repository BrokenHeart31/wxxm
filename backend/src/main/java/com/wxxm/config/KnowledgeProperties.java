package com.wxxm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 知识库配置（`wxxm.knowledge.*`，`T-P401~T-P403`）。
 *
 * <p>三段：embedding（模型与维度）、chunk（分块参数）、retrieval（召回参数）。
 * **不含凭据**：Ollama 默认本机回环；云端 embedding 属于 P5，不在本轮。
 */
@ConfigurationProperties(prefix = "wxxm.knowledge")
public class KnowledgeProperties {

    private final Embedding embedding = new Embedding();
    private final Chunk chunk = new Chunk();
    private final Retrieval retrieval = new Retrieval();
    private final Rebuild rebuild = new Rebuild();

    public Embedding getEmbedding() {
        return embedding;
    }

    public Chunk getChunk() {
        return chunk;
    }

    public Retrieval getRetrieval() {
        return retrieval;
    }

    public Rebuild getRebuild() {
        return rebuild;
    }

    /**
     * `wxxm.knowledge.rebuild.*`：重建任务的租约。
     *
     * <p>为什么需要租约：进程崩溃后 `kb_index_run` 会留下 `status=0` 的记录，
     * 没有租约就只能靠"无条件把 status=0 判死"，而那会误杀正在跑的任务（审测 `P1-05`）。
     * 有了心跳，只有"心跳停了"才算中断。
     */
    public static class Rebuild {

        /**
         * 租约秒数：心跳超过这个时间没刷新，才允许判定任务中断。
         *
         * <p>默认 900 s，比"单篇 10MB 手册在 CPU 上向量化"的最坏耗时长得多；
         * 调小能更快回收崩溃任务，但可能误判慢任务。
         */
        private int leaseSeconds = 900;

        public int getLeaseSeconds() {
            return leaseSeconds;
        }

        public void setLeaseSeconds(int leaseSeconds) {
            this.leaseSeconds = leaseSeconds;
        }
    }

    /** `wxxm.knowledge.embedding.*`。 */
    public static class Embedding {

        /** `ollama`（默认，真实语义）/ `hashing`（离线确定性，仅非 prod）。 */
        private String provider = "ollama";

        /** 单批文本数上限。 */
        private int batchSize = 16;

        private final Ollama ollama = new Ollama();

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public Ollama getOllama() {
            return ollama;
        }
    }

    /** `wxxm.knowledge.embedding.ollama.*`。 */
    public static class Ollama {

        private String baseUrl = "http://127.0.0.1:11434";
        private String model = "bge-m3";
        /** 维度必须与模型一致；换模型 = 改这里 + 全量重建索引。 */
        private int dimension = 1024;
        private int timeoutSeconds = 30;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public int getDimension() {
            return dimension;
        }

        public void setDimension(int dimension) {
            this.dimension = dimension;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }
    }

    /** `wxxm.knowledge.chunk.*`。 */
    public static class Chunk {

        private int maxChars = 900;
        private int overlapChars = 120;
        private int tableMaxChars = 1600;

        public int getMaxChars() {
            return maxChars;
        }

        public void setMaxChars(int maxChars) {
            this.maxChars = maxChars;
        }

        public int getOverlapChars() {
            return overlapChars;
        }

        public void setOverlapChars(int overlapChars) {
            this.overlapChars = overlapChars;
        }

        public int getTableMaxChars() {
            return tableMaxChars;
        }

        public void setTableMaxChars(int tableMaxChars) {
            this.tableMaxChars = tableMaxChars;
        }
    }

    /** `wxxm.knowledge.retrieval.*`。 */
    public static class Retrieval {

        private int topK = 5;
        private int maxTopK = 20;
        /**
         * 向量余弦下限：达到它即视为命中（BGE-M3 的绝对值偏低且压缩，
         * 0.55 是评测集标定结果，见 `docs/test/2026-11-04-t404-retrieval-eval.md`）。
         */
        private double minSimilarity = 0.55;
        /**
         * IDF 加权查询覆盖率下限（0~1）：字面证据足够时，即使余弦不高也算命中。
         *
         * <p>它替代了原先的"归一化词法分数阈值"——后者按本轮最高分归一，恒有 1.0，
         * 无法判断相关性，只能排序（`ADR-0071`）。
         */
        private double minCoverage = 0.18;
        /**
         * 流式扫描的单批行数。
         *
         * <p>它**不是**候选上限：检索会把所有可见块都扫一遍（审测 `P1-01` 的修复要求），
         * 这个值只决定"一次从数据库取多少行进内存"。调大省往返、费内存；调小反之。
         */
        private int batchSize = 2000;
        /**
         * 单次检索的最大扫描块数（安全阀，不是截断策略）。
         *
         * <p>正常规模永远碰不到；一旦触发，响应里 `truncated=true` 并打 WARN，
         * 让"结果可能不完整"成为可见事实，而不是静默地少给几条。
         */
        private int maxScanChunks = 200000;
        /** RRF 常数（经验值 60，越大越平滑）。 */
        private int rrfK = 60;

        public int getTopK() {
            return topK;
        }

        public void setTopK(int topK) {
            this.topK = topK;
        }

        public int getMaxTopK() {
            return maxTopK;
        }

        public void setMaxTopK(int maxTopK) {
            this.maxTopK = maxTopK;
        }

        public double getMinSimilarity() {
            return minSimilarity;
        }

        public void setMinSimilarity(double minSimilarity) {
            this.minSimilarity = minSimilarity;
        }

        public double getMinCoverage() {
            return minCoverage;
        }

        public void setMinCoverage(double minCoverage) {
            this.minCoverage = minCoverage;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public int getMaxScanChunks() {
            return maxScanChunks;
        }

        public void setMaxScanChunks(int maxScanChunks) {
            this.maxScanChunks = maxScanChunks;
        }

        public int getRrfK() {
            return rrfK;
        }

        public void setRrfK(int rrfK) {
            this.rrfK = rrfK;
        }
    }
}
