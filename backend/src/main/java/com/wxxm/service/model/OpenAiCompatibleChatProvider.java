package com.wxxm.service.model;

import com.wxxm.common.JsonSupport;
import com.wxxm.common.stream.BoundedLineStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * OpenAI 兼容 Chat Completions Provider（云端；`T-P502` / `ADR-0074`）。
 *
 * <p><b>只依赖协议，不依赖厂商</b>：`POST {baseUrl}/chat/completions`，
 * 请求/响应字段按 OpenAI Chat Completions 规范；厂商差异（结构化输出能力、是否返回 usage、
 * 流式 usage 开关）由配置表达，**不在业务层写 if 厂商**。
 *
 * <p><b>结构化输出三档</b>（`wxxm.assistant.provider.cloud.structured-output`）：
 * <ul>
 *   <li>{@code json_schema}：`response_format.json_schema`（严格模式，支持的服务用它）；</li>
 *   <li>{@code json_object}：只要求"输出 JSON 对象"（兼容面更广，schema 由上层校验兜底）；</li>
 *   <li>{@code none}：不传 `response_format`（仅用于排查；结构化回答会退化为"靠 Prompt 约束"）。</li>
 * </ul>
 * 无论哪一档，**校验都在上层**：Provider 不解析业务 JSON。
 *
 * <p><b>凭据纪律</b>：key 只在内存；不写日志、不进异常消息、不进 `model_call_log`；
 * 错误响应只提取 `error.type`/`error.code`，不回显原文（可能含请求片段）。
 *
 * <p><b>usage 诚实</b>：服务端返回 `usage` 才记 token；不返回就是 null（上层标"估算"），
 * 本层不做任何 token 估算。
 */
public class OpenAiCompatibleChatProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleChatProvider.class);

    private final String baseUrl;
    private final String model;
    private final String apiKey;
    private final int contextTokens;
    private final int defaultTimeoutMs;
    private final int maxOutputTokens;
    private final String structuredOutput;
    private final boolean streamIncludeUsage;
    private final String providerId;
    /** 流式读取的两行之间最大间隔（毫秒）：防止对端挂起时线程被永久占用。 */
    private final long streamIdleTimeoutMs;
    private final HttpClient http;

    /**
     * @param baseUrl            服务根地址（通常以 `/v1` 结尾；不要带 `/chat/completions`）
     * @param model              模型标识（如 `deepseek-chat` / `qwen-plus`）
     * @param apiKey             凭据（只来自环境变量；为空则 {@link #configured()} 为 false）
     * @param contextTokens      上下文窗口（token）
     * @param defaultTimeoutMs   单次调用超时（毫秒）
     * @param maxOutputTokens    输出上限（同时是成本上限的第一道闸）
     * @param structuredOutput   `json_schema` / `json_object` / `none`
     * @param streamIncludeUsage 流式请求是否带 `stream_options.include_usage`
     * @param providerId         落库标识（默认 `openai-compatible`）
     */
    public OpenAiCompatibleChatProvider(String baseUrl, String model, String apiKey, int contextTokens,
                                        int defaultTimeoutMs, int maxOutputTokens, String structuredOutput,
                                        boolean streamIncludeUsage, String providerId) {
        this(baseUrl, model, apiKey, contextTokens, defaultTimeoutMs, maxOutputTokens, structuredOutput,
                streamIncludeUsage, providerId, 30_000L);
    }

    public OpenAiCompatibleChatProvider(String baseUrl, String model, String apiKey, int contextTokens,
                                        int defaultTimeoutMs, int maxOutputTokens, String structuredOutput,
                                        boolean streamIncludeUsage, String providerId,
                                        long streamIdleTimeoutMs) {
        this.baseUrl = normalize(baseUrl);
        this.model = model == null ? "" : model.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.contextTokens = contextTokens;
        this.defaultTimeoutMs = defaultTimeoutMs;
        this.maxOutputTokens = maxOutputTokens;
        this.structuredOutput = structuredOutput == null ? "json_schema" : structuredOutput.trim().toLowerCase();
        this.streamIncludeUsage = streamIncludeUsage;
        this.providerId = providerId == null || providerId.isBlank() ? "openai-compatible" : providerId.trim();
        this.streamIdleTimeoutMs = streamIdleTimeoutMs > 0 ? streamIdleTimeoutMs : 30_000L;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    private static String normalize(String url) {
        String value = url == null ? "" : url.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    @Override
    public String providerId() {
        return providerId;
    }

    @Override
    public String modelId() {
        return model;
    }

    @Override
    public String providerKind() {
        return "CLOUD";
    }

    @Override
    public int defaultTimeoutMs() {
        return defaultTimeoutMs;
    }

    @Override
    public boolean configured() {
        return !baseUrl.isBlank() && !model.isBlank() && !apiKey.isBlank();
    }

    /**
     * 云端模型的"构建标识"：不主动发探测请求（会产生额外计费）。
     * 真实版本取响应里的 `model` 字段（多数厂商返回带日期的快照名），见 {@link #generate}。
     */
    @Override
    public String modelRevision() {
        return null;
    }

    @Override
    public LlmCapabilities capabilities() {
        return new LlmCapabilities(contextTokens, !"none".equals(structuredOutput), true);
    }

    @Override
    public ChatResult generate(ChatRequest request) {
        assertConfigured();
        if (request.messages().isEmpty()) {
            throw new LlmException.BadResponse("生成请求缺少消息");
        }
        long timeoutMs = request.timeoutMs() > 0 ? request.timeoutMs() : defaultTimeoutMs;
        int maxChars = request.maxChars() > 0 ? request.maxChars() : 16_000;
        String body = JsonSupport.toJson(payload(request, false));
        HttpRequest httpRequest = buildRequest(body, timeoutMs, false);

        long startedAt = System.nanoTime();
        try {
            HttpResponse<String> response = http.send(httpRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
            if (response.statusCode() != 200) {
                throw mapHttpError(response.statusCode(), response.body());
            }
            JsonNode root;
            try {
                root = JsonSupport.readTree(response.body());
            } catch (RuntimeException ex) {
                throw new LlmException.BadResponse("云端响应不是合法 JSON", ex);
            }
            if (root == null) {
                throw new LlmException.BadResponse("云端响应为空");
            }
            JsonNode choice = root.path("choices").path(0);
            String finishReason = choice.path("finish_reason").asString(null);
            String text = choice.path("message").path("content").asString(null);
            if (text == null || text.isBlank()) {
                if ("content_filter".equalsIgnoreCase(finishReason)) {
                    throw new LlmException.Blocked("云端内容策略拦截（content_filter）");
                }
                throw new LlmException.BadResponse("云端响应缺少 choices[0].message.content");
            }
            if (text.length() > maxChars) {
                throw new LlmException.BadResponse(
                        "云端生成结果 " + text.length() + " 字符超过上限 " + maxChars + "（判失败，不截断冒充）");
            }
            Integer promptTokens = intOrNull(root.path("usage").path("prompt_tokens"));
            Integer completionTokens = intOrNull(root.path("usage").path("completion_tokens"));
            String revision = revisionOf(root);
            log.info("云端生成完成 provider={} model={} inChars={} outChars={} elapsedMs={} promptTokens={} completionTokens={} finish={} usage={}",
                    providerId, model, request.totalChars(), text.length(), elapsedMs, promptTokens,
                    completionTokens, finishReason, promptTokens != null && completionTokens != null);
            return new ChatResult(text, promptTokens, completionTokens, elapsedMs, revision, finishReason);
        } catch (HttpTimeoutException ex) {
            throw new LlmException.Timeout(
                    "云端生成超时（" + Duration.ofMillis(timeoutMs).toSeconds() + "s）", ex);
        } catch (ConnectException ex) {
            throw new LlmException.Unavailable("云端服务连不上：" + hostOf(baseUrl), ex);
        } catch (IOException ex) {
            throw new LlmException.Unavailable("云端请求失败：" + ex.getClass().getSimpleName(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmException.Unavailable("云端请求被中断", ex);
        }
    }

    /**
     * 真流式（SSE）：`data: {"choices":[{"delta":{"content":"..."}}]}`；`data: [DONE]` 结束。
     *
     * <p>不伪造逐 token：服务端给多少增量就发多少；没有增量就一个都不发。
     */
    @Override
    public ChatResult generateStream(ChatRequest request, Consumer<String> onDelta) {
        assertConfigured();
        if (request.messages().isEmpty()) {
            throw new LlmException.BadResponse("生成请求缺少消息");
        }
        long timeoutMs = request.timeoutMs() > 0 ? request.timeoutMs() : defaultTimeoutMs;
        int maxChars = request.maxChars() > 0 ? request.maxChars() : 16_000;
        String body = JsonSupport.toJson(payload(request, true));
        HttpRequest httpRequest = buildRequest(body, timeoutMs, true);

        long startedAt = System.nanoTime();
        long deadline = startedAt + timeoutMs * 1_000_000L;
        StringBuilder accumulated = new StringBuilder();
        Integer promptTokens = null;
        Integer completionTokens = null;
        String finishReason = null;
        String revision = null;
        int chunks = 0;
        try {
            HttpResponse<Stream<String>> response = http.send(httpRequest, HttpResponse.BodyHandlers.ofLines());
            try (BoundedLineStream lines = BoundedLineStream.of(response.body())) {
                if (response.statusCode() != 200) {
                    StringBuilder errorBody = new StringBuilder();
                    for (int i = 0; i < 10; i++) {
                        String part = lines.next(streamIdleTimeoutMs, deadline);
                        if (part == null) {
                            break;
                        }
                        errorBody.append(part);
                    }
                    throw mapHttpError(response.statusCode(), errorBody.toString());
                }
                String line;
                while ((line = lines.next(streamIdleTimeoutMs, deadline)) != null) {
                    if (line.isBlank() || line.startsWith(":")) {
                        continue;
                    }
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring(5).trim();
                    if ("[DONE]".equals(data)) {
                        break;
                    }
                    JsonNode node;
                    try {
                        node = JsonSupport.readTree(data);
                    } catch (RuntimeException ex) {
                        throw new LlmException.BadResponse("云端流式数据不是合法 JSON", ex);
                    }
                    if (node == null) {
                        continue;
                    }
                    if (node.path("error").isObject()) {
                        throw mapStreamError(node.path("error"));
                    }
                    JsonNode usage = node.path("usage");
                    if (usage.isObject()) {
                        promptTokens = intOrNull(usage.path("prompt_tokens"));
                        completionTokens = intOrNull(usage.path("completion_tokens"));
                    }
                    revision = revisionOf(node) != null ? revisionOf(node) : revision;
                    JsonNode choice = node.path("choices").path(0);
                    String reason = choice.path("finish_reason").asString(null);
                    if (reason != null && !reason.isBlank()) {
                        finishReason = reason;
                    }
                    String delta = choice.path("delta").path("content").asString("");
                    if (!delta.isEmpty()) {
                        accumulated.append(delta);
                        if (accumulated.length() > maxChars) {
                            throw new LlmException.BadResponse(
                                    "云端流式结果超过上限 " + maxChars + " 字符（判失败，不截断冒充）");
                        }
                        chunks++;
                        emit(onDelta, delta);
                    }
                }
            }
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
            String text = accumulated.toString();
            if (text.isBlank()) {
                if ("content_filter".equalsIgnoreCase(finishReason)) {
                    throw new LlmException.Blocked("云端内容策略拦截（content_filter）");
                }
                throw new LlmException.BadResponse("云端流式生成未返回任何文本");
            }
            log.info("云端流式生成完成 provider={} model={} inChars={} outChars={} chunks={} elapsedMs={} promptTokens={} completionTokens={}",
                    providerId, model, request.totalChars(), text.length(), chunks, elapsedMs,
                    promptTokens, completionTokens);
            return new ChatResult(text, promptTokens, completionTokens, elapsedMs, revision, finishReason);
        } catch (java.util.concurrent.TimeoutException ex) {
            throw new LlmException.Timeout(
                    "云端流式生成超时（空闲超过 " + streamIdleTimeoutMs + "ms 或总时长 "
                            + Duration.ofMillis(timeoutMs).toSeconds() + "s）", ex);
        } catch (HttpTimeoutException ex) {
            throw new LlmException.Timeout(
                    "云端流式生成超时（" + Duration.ofMillis(timeoutMs).toSeconds() + "s）", ex);
        } catch (ConnectException ex) {
            throw new LlmException.Unavailable("云端服务连不上：" + hostOf(baseUrl), ex);
        } catch (IOException ex) {
            throw new LlmException.Unavailable("云端流式请求失败：" + ex.getClass().getSimpleName(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmException.Unavailable("云端流式请求被中断", ex);
        }
    }

    private void assertConfigured() {
        if (!configured()) {
            throw new LlmException.Unavailable(
                    "云端 Provider 未配置完整（需要 base-url / model / api-key 三项，凭据只从环境变量读取）");
        }
    }

    private Map<String, Object> payload(ChatRequest request, boolean stream) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        List<Map<String, String>> messages = new ArrayList<>(request.messages().size());
        for (ChatMessage message : request.messages()) {
            Map<String, String> item = new LinkedHashMap<>(2);
            item.put("role", message.role());
            item.put("content", message.content() == null ? "" : message.content());
            messages.add(item);
        }
        payload.put("messages", messages);
        payload.put("temperature", 0.2);
        payload.put("max_tokens", maxOutputTokens);
        payload.put("stream", stream);
        if (stream && streamIncludeUsage) {
            payload.put("stream_options", Map.of("include_usage", true));
        }
        if (request.jsonSchema() != null && !request.jsonSchema().isBlank()) {
            switch (structuredOutput) {
                case "json_schema" -> payload.put("response_format", Map.of(
                        "type", "json_schema",
                        "json_schema", Map.of(
                                "name", "repair_analysis",
                                "strict", true,
                                "schema", JsonSupport.fromJson(request.jsonSchema()))));
                case "json_object" -> payload.put("response_format", Map.of("type", "json_object"));
                default -> {
                    // none：不传 response_format（结构约束仅靠 Prompt）
                }
            }
        }
        return payload;
    }

    private HttpRequest buildRequest(String body, long timeoutMs, boolean stream) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (stream) {
            builder.header("Accept", "text/event-stream");
        }
        return builder.build();
    }

    /**
     * HTTP 错误 → 闭集异常。
     *
     * <p>**不回显响应正文**：部分厂商的错误体里会带请求片段（= prompt），
     * 落进 `error_brief` 就等于把工单内容写进日志表。只取 `error.type`/`error.code`。
     */
    private LlmException mapHttpError(int status, String body) {
        String kind = errorKind(body);
        String suffix = kind.isBlank() ? "" : "（" + kind + "）";
        if (status == 401 || status == 403) {
            return new LlmException.Blocked("云端凭据无效或无权限（HTTP " + status + "）" + suffix);
        }
        if (status == 404) {
            return new LlmException.ModelNotFound("云端模型不存在：" + model + "（HTTP 404）" + suffix);
        }
        if (status == 429) {
            return new LlmException.Unavailable("云端限流（HTTP 429）" + suffix);
        }
        if (status >= 500) {
            return new LlmException.Unavailable("云端服务返回 HTTP " + status + suffix);
        }
        return new LlmException.Blocked("云端拒绝请求（HTTP " + status + "）" + suffix);
    }

    private LlmException mapStreamError(JsonNode error) {
        String type = error.path("type").asString("");
        String code = error.path("code").asString("");
        String kind = !type.isBlank() ? type : code;
        if ("content_filter".equalsIgnoreCase(code) || "content_policy_violation".equalsIgnoreCase(type)) {
            return new LlmException.Blocked("云端内容策略拦截（" + kind + "）");
        }
        return new LlmException.Unavailable("云端流式返回错误" + (kind.isBlank() ? "" : "（" + kind + "）"));
    }

    private static String errorKind(String body) {
        try {
            JsonNode root = JsonSupport.readTree(body);
            if (root == null) {
                return "";
            }
            JsonNode error = root.path("error");
            String type = error.path("type").asString("");
            String code = error.path("code").asString("");
            String kind = !code.isBlank() ? code : type;
            return kind.length() > 60 ? kind.substring(0, 60) : kind;
        } catch (RuntimeException ex) {
            return "";
        }
    }

    private static void emit(Consumer<String> onDelta, String delta) {
        if (onDelta == null) {
            return;
        }
        try {
            onDelta.accept(delta);
        } catch (RuntimeException ex) {
            throw new LlmException.StreamAborted("流式输出被中断：" + ex.getClass().getSimpleName(), ex);
        }
    }

    private static String revisionOf(JsonNode node) {
        String value = node.path("model").asString(null);
        return value == null || value.isBlank() ? null : value;
    }

    private static Integer intOrNull(JsonNode node) {
        return node != null && node.canConvertToInt() ? node.asInt() : null;
    }

    private static String hostOf(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getHost() == null ? "（地址非法）" : uri.getHost();
        } catch (RuntimeException ex) {
            return "（地址非法）";
        }
    }
}
