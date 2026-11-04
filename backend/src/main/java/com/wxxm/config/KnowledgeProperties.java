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

    public Embedding getEmbedding() {
        return embedding;
    }

    public Chunk getChunk() {
        return chunk;
    }

    public Retrieval getRetrieval() {
        return retrieval;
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
        /** 向量余弦阈值（低于它且词法也低 → 判为"没有相关内容"）。 */
        private double minSimilarity = 0.25;
        /** BM25 归一化阈值（0~1）。 */
        private double minLexical = 0.2;
        /** 单次检索载入的候选块上限（防止全表进堆）。 */
        private int candidateLimit = 2000;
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

        public double getMinLexical() {
            return minLexical;
        }

        public void setMinLexical(double minLexical) {
            this.minLexical = minLexical;
        }

        public int getCandidateLimit() {
            return candidateLimit;
        }

        public void setCandidateLimit(int candidateLimit) {
            this.candidateLimit = candidateLimit;
        }

        public int getRrfK() {
            return rrfK;
        }

        public void setRrfK(int rrfK) {
            this.rrfK = rrfK;
        }
    }
}
