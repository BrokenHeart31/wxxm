package com.wxxm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 智能维修助手配置（`wxxm.assistant.*`，`T-P501` / `ADR-0073`；P5 二轮扩展 `ADR-0074`/`ADR-0075`）。
 *
 * <p>生成模型与 embedding 模型**分开配置**（设计 04 §4 的解耦决定）：
 * 换生成模型不影响索引；换 embedding 才需要重建。
 *
 * <p>**凭据纪律**：本类只从环境变量绑定（`WXXM_ASSISTANT_CLOUD_API_KEY`），
 * 不写默认值、不进日志、不进 `model_call_log`、不回传前端；
 * 价格是配置数据（不硬编码在 Java 里），版本号随价格一起落库以便复算。
 */
@ConfigurationProperties(prefix = "wxxm.assistant")
public class AssistantProperties {

    private final Provider provider = new Provider();
    private final Context context = new Context();
    private final Generation generation = new Generation();
    private final Routing routing = new Routing();
    private final Limits limits = new Limits();

    public Provider getProvider() {
        return provider;
    }

    public Context getContext() {
        return context;
    }

    public Generation getGeneration() {
        return generation;
    }

    public Routing getRouting() {
        return routing;
    }

    public Limits getLimits() {
        return limits;
    }

    /** `wxxm.assistant.provider.*`：生成 Provider 选择（本地 + 可选云端）。 */
    public static class Provider {

        /** 本地 Provider：`ollama`（默认）/ `fake`（仅开发测试，prod 启动失败）。 */
        private String chat = "ollama";

        private final Ollama ollama = new Ollama();
        private final Cloud cloud = new Cloud();

        /** fake 模式（ok / no-citations / insufficient / bad-json / offline / timeout / stream-abort）。 */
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

        public Cloud getCloud() {
            return cloud;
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
        /** 流式读取的两行之间最大间隔（毫秒）：超过即判超时并释放线程（ADR-0079）。 */
        private long streamIdleTimeoutMs = 30_000;
        /** 单次生成输出上限（token）：下推为 Ollama `num_predict`，与云端 `max_tokens` 同口径。 */
        private int maxOutputTokens = 1200;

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

        public long getStreamIdleTimeoutMs() {
            return streamIdleTimeoutMs;
        }

        public void setStreamIdleTimeoutMs(long streamIdleTimeoutMs) {
            this.streamIdleTimeoutMs = streamIdleTimeoutMs;
        }

        public int getMaxOutputTokens() {
            return maxOutputTokens;
        }

        public void setMaxOutputTokens(int maxOutputTokens) {
            this.maxOutputTokens = maxOutputTokens;
        }
    }

    /**
     * `wxxm.assistant.provider.cloud.*`：云端 Provider（OpenAI 兼容协议）。
     *
     * <p>`chat` 三值：`none`（不装配云端）/ `openai`（真实云端）/ `fake`（仅测试装配）。
     * `enabled` 是**管理员授权开关**：即使装配了云端，未开启也不允许任何请求外发。
     */
    public static class Cloud {

        /** `none` / `openai` / `fake`。 */
        private String chat = "none";
        /** 管理员授权：false 时任何路由模式都不会访问云端。 */
        private boolean enabled = false;
        /** 服务根地址（含 `/v1` 等前缀；不要带 `/chat/completions`）。 */
        private String baseUrl = "";
        /** 模型标识（如 `deepseek-chat`）。 */
        private String model = "";
        /** 凭据：**只**从环境变量 `WXXM_ASSISTANT_CLOUD_API_KEY` 绑定。 */
        private String apiKey = "";
        /** 上下文窗口（token）。 */
        private int contextTokens = 128_000;
        /** 单次调用超时（毫秒）。 */
        private int timeoutMs = 60_000;
        /** 流式读取的两行之间最大间隔（毫秒）：超过即判超时并释放线程（ADR-0079）。 */
        private long streamIdleTimeoutMs = 30_000;
        /** 输出上限（token；同时是成本上限的第一道闸）。 */
        private int maxOutputTokens = 1200;
        /** `json_schema` / `json_object` / `none`。 */
        private String structuredOutput = "json_schema";
        /** 流式请求是否带 `stream_options.include_usage`（部分兼容服务不认这个字段）。 */
        private boolean streamIncludeUsage = true;
        /** 落库标识（默认 `openai-compatible`）。 */
        private String providerId = "openai-compatible";
        /** 允许的模型列表（空 = 只允许 {@link #model}；配了列表则当前 model 必须在列表内）。 */
        private List<String> allowedModels = new ArrayList<>();
        private final Price price = new Price();

        public String getChat() {
            return chat;
        }

        public void setChat(String chat) {
            this.chat = chat;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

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

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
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

        public long getStreamIdleTimeoutMs() {
            return streamIdleTimeoutMs;
        }

        public void setStreamIdleTimeoutMs(long streamIdleTimeoutMs) {
            this.streamIdleTimeoutMs = streamIdleTimeoutMs;
        }

        public int getMaxOutputTokens() {
            return maxOutputTokens;
        }

        public void setMaxOutputTokens(int maxOutputTokens) {
            this.maxOutputTokens = maxOutputTokens;
        }

        public String getStructuredOutput() {
            return structuredOutput;
        }

        public void setStructuredOutput(String structuredOutput) {
            this.structuredOutput = structuredOutput;
        }

        public boolean isStreamIncludeUsage() {
            return streamIncludeUsage;
        }

        public void setStreamIncludeUsage(boolean streamIncludeUsage) {
            this.streamIncludeUsage = streamIncludeUsage;
        }

        public String getProviderId() {
            return providerId;
        }

        public void setProviderId(String providerId) {
            this.providerId = providerId;
        }

        public List<String> getAllowedModels() {
            return allowedModels;
        }

        public void setAllowedModels(List<String> allowedModels) {
            this.allowedModels = allowedModels == null ? new ArrayList<>() : allowedModels;
        }

        public Price getPrice() {
            return price;
        }
    }

    /**
     * `wxxm.assistant.provider.cloud.price.*`：价格表（**配置数据，不是代码常量**）。
     *
     * <p>单位是"货币最小单位的百万分之一"（micros）：`1 CNY = 1_000_000 micros`。
     * 价格为 0 表示"不计算成本"（此时 estimated_cost_micros 记 0，仍保留币种与版本）。
     */
    public static class Price {

        /** 每 1K 输入 token 的价格（micros）。 */
        private long inputPer1kMicros = 0;
        /** 每 1K 输出 token 的价格（micros）。 */
        private long outputPer1kMicros = 0;
        /** 币种（ISO 4217，如 CNY / USD）。 */
        private String currency = "CNY";
        /** 价格配置版本（落 `model_call_log.price_version`，便于复算）。 */
        private String version = "unset";

        public long getInputPer1kMicros() {
            return inputPer1kMicros;
        }

        public void setInputPer1kMicros(long inputPer1kMicros) {
            this.inputPer1kMicros = inputPer1kMicros;
        }

        public long getOutputPer1kMicros() {
            return outputPer1kMicros;
        }

        public void setOutputPer1kMicros(long outputPer1kMicros) {
            this.outputPer1kMicros = outputPer1kMicros;
        }

        public String getCurrency() {
            return currency;
        }

        public void setCurrency(String currency) {
            this.currency = currency;
        }

        public String getVersion() {
            return version;
        }

        public void setVersion(String version) {
            this.version = version;
        }
    }

    /** `wxxm.assistant.routing.*`：路由与降级授权（`ADR-0074`）。 */
    public static class Routing {

        /** 默认路由模式：`LOCAL_ONLY`（默认不访问云端）。 */
        private String mode = "LOCAL_ONLY";
        /** 允许请求指定的模式集合（默认只允许 LOCAL_ONLY；CLOUD_ONLY/AUTO 需管理员显式开放）。 */
        private List<String> allowedModes = new ArrayList<>(List.of("LOCAL_ONLY"));
        /** 是否允许本地失败后降级到云端（默认 false；必须管理员显式开启）。 */
        private boolean allowCloudFallback = false;
        /**
         * AUTO 模式下"上下文达到该字符数就优先云端"（0 = 关闭该规则）。
         *
         * <p>默认 0：不把未经验证的"长上下文优先云端"写死；开启前应先用真实语料标定。
         */
        private int autoCloudContextChars = 0;

        public String getMode() {
            return mode;
        }

        public void setMode(String mode) {
            this.mode = mode;
        }

        public List<String> getAllowedModes() {
            return allowedModes;
        }

        public void setAllowedModes(List<String> allowedModes) {
            this.allowedModes = allowedModes == null ? new ArrayList<>() : allowedModes;
        }

        public boolean isAllowCloudFallback() {
            return allowCloudFallback;
        }

        public void setAllowCloudFallback(boolean allowCloudFallback) {
            this.allowCloudFallback = allowCloudFallback;
        }

        public int getAutoCloudContextChars() {
            return autoCloudContextChars;
        }

        public void setAutoCloudContextChars(int autoCloudContextChars) {
            this.autoCloudContextChars = autoCloudContextChars;
        }
    }

    /** `wxxm.assistant.limits.*`：输入/输出/频率/预算限额（`ADR-0074`）。 */
    public static class Limits {

        /** 单次请求允许的最大输入字符（工单段 + 知识段 + 历史 + 问题）。 */
        private int maxInputChars = 12_000;
        /** 单用户每分钟请求上限（进程内滑动窗口；多实例部署时按实例生效）。 */
        private int perUserPerMinute = 10;
        /** 云端每日预算（micros；0 = 不允许云端花费；负数 = 不限额）。 */
        private long dailyCloudBudgetMicros = 0;
        /** 云端每月预算（micros；0 = 不允许云端花费；负数 = 不限额）。 */
        private long monthlyCloudBudgetMicros = 0;
        /** 多轮对话进入 Prompt 的历史消息条数上限（最近 N 条）。 */
        private int historyMessages = 6;
        /** 历史单条消息进入 Prompt 的字符上限（助手回答只取摘要）。 */
        private int historyMessageChars = 500;
        /** 云端预算预留的存活时间（秒）：进程崩溃后由懒清扫按此回收（ADR-0078）。 */
        private int budgetReservationTtlSeconds = 300;
        /** P95 可信所需的最小样本量（低于此值只报数、不当作服务水平指标）。 */
        private int p95MinSample = 20;

        public int getBudgetReservationTtlSeconds() {
            return budgetReservationTtlSeconds;
        }

        public int getP95MinSample() {
            return p95MinSample;
        }

        public void setP95MinSample(int p95MinSample) {
            this.p95MinSample = p95MinSample;
        }

        public void setBudgetReservationTtlSeconds(int budgetReservationTtlSeconds) {
            this.budgetReservationTtlSeconds = budgetReservationTtlSeconds;
        }

        public int getMaxInputChars() {
            return maxInputChars;
        }

        public void setMaxInputChars(int maxInputChars) {
            this.maxInputChars = maxInputChars;
        }

        public int getPerUserPerMinute() {
            return perUserPerMinute;
        }

        public void setPerUserPerMinute(int perUserPerMinute) {
            this.perUserPerMinute = perUserPerMinute;
        }

        public long getDailyCloudBudgetMicros() {
            return dailyCloudBudgetMicros;
        }

        public void setDailyCloudBudgetMicros(long dailyCloudBudgetMicros) {
            this.dailyCloudBudgetMicros = dailyCloudBudgetMicros;
        }

        public long getMonthlyCloudBudgetMicros() {
            return monthlyCloudBudgetMicros;
        }

        public void setMonthlyCloudBudgetMicros(long monthlyCloudBudgetMicros) {
            this.monthlyCloudBudgetMicros = monthlyCloudBudgetMicros;
        }

        public int getHistoryMessages() {
            return historyMessages;
        }

        public void setHistoryMessages(int historyMessages) {
            this.historyMessages = historyMessages;
        }

        public int getHistoryMessageChars() {
            return historyMessageChars;
        }

        public void setHistoryMessageChars(int historyMessageChars) {
            this.historyMessageChars = historyMessageChars;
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
