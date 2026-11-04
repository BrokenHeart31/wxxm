package com.wxxm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 智能维修助手配置（`wxxm.assistant.*`，`T-P501` / `ADR-0073`）。
 *
 * <p>生成模型与 embedding 模型**分开配置**（设计 04 §4 的解耦决定）：
 * 换生成模型不影响索引；换 embedding 才需要重建。
 *
 * <p>**不含凭据**：本地 Ollama 回环；云端 Provider 属第二轮，届时再引入 key 管理。
 */
@ConfigurationProperties(prefix = "wxxm.assistant")
public class AssistantProperties {

    private final Provider provider = new Provider();
    private final Context context = new Context();
    private final Generation generation = new Generation();

    public Provider getProvider() {
        return provider;
    }

    public Context getContext() {
        return context;
    }

    public Generation getGeneration() {
        return generation;
    }

    /** `wxxm.assistant.provider.*`：生成 Provider 选择。 */
    public static class Provider {

        /** `ollama`（默认）/ `fake`（仅开发测试，prod 启动失败）。云端 Provider 属第二轮。 */
        private String chat = "ollama";

        private final Ollama ollama = new Ollama();

        /** fake 模式（ok / no-citations / insufficient / bad-json / offline / timeout）。 */
        private String fakeMode = "ok";

        public String getChat() {
            return chat;
        }

        public void setChat(String chat) {
            this.chat = chat;
        }

        public Ollama getOllama() {
            return ollama;
        }

        public String getFakeMode() {
            return fakeMode;
        }

        public void setFakeMode(String fakeMode) {
            this.fakeMode = fakeMode;
        }
    }

    /** `wxxm.assistant.provider.ollama.*`。 */
    public static class Ollama {

        private String baseUrl = "http://127.0.0.1:11434";
        /** 生成模型 tag（记录 digest 到 model_call_log；不用漂移的 latest 当记录口径）。 */
        private String model = "qwen3:4b-instruct";
        /** 上下文窗口（token）：上下文预算的依据，同时是 Ollama `num_ctx`。 */
        private int contextTokens = 8192;
        /** 单次生成默认超时（毫秒）：CPU 上 4B 模型约 30~90s，默认留足余量。 */
        private int timeoutMs = 180_000;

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

        public int getContextTokens() {
            return contextTokens;
        }

        public void setContextTokens(int contextTokens) {
            this.contextTokens = contextTokens;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }
    }

    /** `wxxm.assistant.context.*`：RAG 上下文预算（设计 35 §4）。 */
    public static class Context {

        /** 检索 Top-K（进入上下文的片段数上限）。 */
        private int topK = 6;
        /** Top-K 上限（请求参数限幅）。 */
        private int maxTopK = 10;
        /** 知识上下文总字符预算（约 4K token，中文 token ≈ chars/1.5）。 */
        private int knowledgeChars = 6000;
        /** 单个片段字符上限：超预算整块丢弃（不半句截断关键步骤），并计数。 */
        private int singleChunkMaxChars = 1200;
        /** 同一文档最多进入上下文的片段数（防止单文档霸占上下文）。 */
        private int maxChunksPerDoc = 3;
        /** 工单上下文字符上限。 */
        private int orderChars = 600;
        /** 用户问题字符上限（超长截断并在响应里说明）。 */
        private int questionMaxChars = 500;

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

        public int getKnowledgeChars() {
            return knowledgeChars;
        }

        public void setKnowledgeChars(int knowledgeChars) {
            this.knowledgeChars = knowledgeChars;
        }

        public int getSingleChunkMaxChars() {
            return singleChunkMaxChars;
        }

        public void setSingleChunkMaxChars(int singleChunkMaxChars) {
            this.singleChunkMaxChars = singleChunkMaxChars;
        }

        public int getMaxChunksPerDoc() {
            return maxChunksPerDoc;
        }

        public void setMaxChunksPerDoc(int maxChunksPerDoc) {
            this.maxChunksPerDoc = maxChunksPerDoc;
        }

        public int getOrderChars() {
            return orderChars;
        }

        public void setOrderChars(int orderChars) {
            this.orderChars = orderChars;
        }

        public int getQuestionMaxChars() {
            return questionMaxChars;
        }

        public void setQuestionMaxChars(int questionMaxChars) {
            this.questionMaxChars = questionMaxChars;
        }
    }

    /** `wxxm.assistant.generation.*`：生成与校验参数。 */
    public static class Generation {

        /** 响应字符上限（超限判 BadResponse，不截断冒充）。 */
        private int maxResponseChars = 16_000;
        /** 缺少必填字段 / 坏 JSON 的重试次数（结构化输出偶发不合 schema；0 = 不重试）。 */
        private int structureRetries = 1;

        public int getMaxResponseChars() {
            return maxResponseChars;
        }

        public void setMaxResponseChars(int maxResponseChars) {
            this.maxResponseChars = maxResponseChars;
        }

        public int getStructureRetries() {
            return structureRetries;
        }

        public void setStructureRetries(int structureRetries) {
            this.structureRetries = structureRetries;
        }
    }
}
