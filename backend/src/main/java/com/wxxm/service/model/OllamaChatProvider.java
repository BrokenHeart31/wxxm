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
 * Ollama Chat 生成实现（`T-P501` / `ADR-0073`；P5 二轮补真流式）。
 *
 * <p><b>与 {@code OllamaEmbeddingProvider} 同构的纪律</b>：
 * <ul>
 *   <li>4xx（除 404）不重试——请求问题重试一万次也一样；404 = 模型不存在，点名报错；</li>
 *   <li>5xx / 超时 / 连接失败映射到闭集异常（{@code Unavailable/Timeout}），
 *       由上层决定 HTTP 语义（503+4701/4702），本层不做 HTTP；</li>
 *   <li>响应大小限制：`maxChars` 超限判 {@code BadResponse}，不截断冒充完整输出
 *       （截断的 JSON 一定解析失败，截断的建议文本会缺尾巴——都不能要）；</li>
 *   <li>日志只记模型、消息数、字符数、耗时、token 用量；**不记消息内容**
 *       （工单与知识片段都在消息里）。</li>
 * </ul>
 *
 * <p><b>流式</b>：Ollama 的 `/api/chat` 在 `stream=true` 时返回 NDJSON（一行一个 JSON），
 * 每行 `message.content` 是增量文本，最后一行 `done=true` 带 usage。本实现按行增量回调；
 * 客户端断连时抛出 {@link LlmException.StreamAborted}，由上层记录"生成中断"而不是"完成"。
 */
public class OllamaChatProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(OllamaChatProvider.class);

    /** 模型版本信息缓存时长（与 embedding 侧一致：digest 不会秒变）。 */
    private static final Duration REVISION_TTL = Duration.ofMinutes(10);
    /** 旧构造器/测试用的默认输出上限；生产以配置 `provider.ollama.max-output-tokens` 为准。 */
    private static final int DEFAULT_MAX_OUTPUT_TOKENS = 1200;

    private final String baseUrl;
    private final String model;
    private final int contextTokens;
    private final int defaultTimeoutMs;
    private final int maxOutputTokens;
    /** 流式读取的两行之间最大间隔（毫秒）；超过即判超时，避免线程被永久占用。 */
    private final long streamIdleTimeoutMs;
    private final HttpClient http;

    private volatile String cachedRevision;
    private volatile long revisionFetchedAt;

    public OllamaChatProvider(String baseUrl, String model, int contextTokens, int defaultTimeoutMs) {
        this(baseUrl, model, contextTokens, defaultTimeoutMs, DEFAULT_MAX_OUTPUT_TOKENS, 30_000L);
    }

    public OllamaChatProvider(String baseUrl, String model, int contextTokens, int defaultTimeoutMs,
                              int maxOutputTokens) {
        this(baseUrl, model, contextTokens, defaultTimeoutMs, maxOutputTokens, 30_000L);
    }

    /**
     * @param maxOutputTokens 单次生成输出上限（下推为 Ollama {@code num_predict}）。
     *                        与云端 {@code max_tokens} 同口径，避免"只限制云端、本地不限"。
     */
    public OllamaChatProvider(String baseUrl, String model, int contextTokens, int defaultTimeoutMs,
                              int maxOutputTokens, long streamIdleTimeoutMs) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.streamIdleTimeoutMs = streamIdleTimeoutMs > 0 ? streamIdleTimeoutMs : 30_000L;
        this.model = model;
        this.contextTokens = contextTokens;
        this.defaultTimeoutMs = defaultTimeoutMs;
        this.maxOutputTokens = Math.max(1, maxOutputTokens);
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Override
    public String providerId() {
        return "ollama";
    }

    @Override
    public String modelId() {
        return model;
    }

    @Override
    public String providerKind() {
        return "LOCAL";
    }

    @Override
    public int defaultTimeoutMs() {
        return defaultTimeoutMs;
    }

    @Override
    public String modelRevision() {
        long now = System.currentTimeMillis();
        if (cachedRevision != null && now - revisionFetchedAt < REVISION_TTL.toMillis()) {
            return cachedRevision;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/tags"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                return cachedRevision;
            }
            for (JsonNode node : JsonSupport.readTree(response.body()).path("models")) {
                String name = node.path("name").asString("");
                if (name.equals(model) || name.equals(model + ":latest") || name.startsWith(model + ":")) {
                    String digest = node.path("digest").asString(null);
                    if (digest != null) {
                        cachedRevision = digest;
                        revisionFetchedAt = now;
                    }
                    return digest;
                }
            }
            return null;
        } catch (IOException | RuntimeException ex) {
            log.debug("读取 ollama 生成模型版本失败（不影响调用）：{}", ex.getClass().getSimpleName());
            return cachedRevision;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return cachedRevision;
        }
    }

    @Override
    public LlmCapabilities capabilities() {
        return new LlmCapabilities(contextTokens, true, true);
    }

    @Override
    public ChatResult generate(ChatRequest request) {
        if (request.messages().isEmpty()) {
            throw new LlmException.BadResponse("生成请求缺少消息");
        }
        long timeoutMs = request.timeoutMs() > 0 ? request.timeoutMs() : defaultTimeoutMs;
        int maxChars = request.maxChars() > 0 ? request.maxChars() : 16_000;
        String body = JsonSupport.toJson(payload(request, false));

        HttpRequest httpRequest = buildRequest(body, timeoutMs);
        long startedAt = System.nanoTime();
        try {
            HttpResponse<String> response = http.send(httpRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
            assertSuccess(response.statusCode(), response.body());
            JsonNode root = JsonSupport.readTree(response.body());
            String text = root.path("message").path("content").asString(null);
            if (text == null || text.isBlank()) {
                throw new LlmException.BadResponse("生成响应缺少 message.content");
            }
            if (text.length() > maxChars) {
                throw new LlmException.BadResponse(
                        "生成结果 " + text.length() + " 字符超过上限 " + maxChars + "（判失败，不截断冒充）");
            }
            Integer promptTokens = intOrNull(root.path("prompt_eval_count"));
            Integer completionTokens = intOrNull(root.path("eval_count"));
            String finishReason = finishReason(root, text.length() >= maxChars);
            log.info("生成完成 provider=ollama model={} messages={} inChars={} outChars={} elapsedMs={} promptTokens={} evalTokens={} finish={}",
                    model, request.messages().size(), request.totalChars(), text.length(), elapsedMs,
                    promptTokens, completionTokens, finishReason);
            return new ChatResult(text, promptTokens, completionTokens, elapsedMs, modelRevision(), finishReason);
        } catch (HttpTimeoutException ex) {
            throw new LlmException.Timeout(
                    "生成请求超时（" + Duration.ofMillis(timeoutMs).toSeconds() + "s）", ex);
        } catch (ConnectException ex) {
            throw new LlmException.Unavailable("生成服务连不上：" + baseUrl, ex);
        } catch (IOException ex) {
            throw new LlmException.Unavailable(
                    "生成请求失败：" + ex.getClass().getSimpleName(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmException.Unavailable("生成请求被中断", ex);
        }
    }

    /**
     * 真流式：`stream=true` 的 NDJSON 逐行解析，增量回调。
     *
     * <p>超时是**整体**的（含读取阶段）：HttpRequest 的 timeout 只覆盖到响应头，
     * 逐行读取时另行按 deadline 检查——否则模型卡在生成中会让请求永远挂着。
     */
    @Override
    public ChatResult generateStream(ChatRequest request, Consumer<String> onDelta) {
        if (request.messages().isEmpty()) {
            throw new LlmException.BadResponse("生成请求缺少消息");
        }
        long timeoutMs = request.timeoutMs() > 0 ? request.timeoutMs() : defaultTimeoutMs;
        int maxChars = request.maxChars() > 0 ? request.maxChars() : 16_000;
        String body = JsonSupport.toJson(payload(request, true));
        HttpRequest httpRequest = buildRequest(body, timeoutMs);

        long startedAt = System.nanoTime();
        long deadline = startedAt + timeoutMs * 1_000_000L;
        StringBuilder accumulated = new StringBuilder();
        Integer promptTokens = null;
        Integer completionTokens = null;
        String finishReason = null;
        int chunks = 0;
        try {
            HttpResponse<Stream<String>> response = http.send(httpRequest,
                    HttpResponse.BodyHandlers.ofLines());
            try (BoundedLineStream lines = BoundedLineStream.of(response.body())) {
                if (response.statusCode() != 200) {
                    StringBuilder errorBody = new StringBuilder();
                    for (int i = 0; i < 5; i++) {
                        String part = lines.next(streamIdleTimeoutMs, deadline);
                        if (part == null) {
                            break;
                        }
                        errorBody.append(part);
                    }
                    assertSuccess(response.statusCode(), errorBody.toString());
                }
                String line;
                while ((line = lines.next(streamIdleTimeoutMs, deadline)) != null) {
                    if (line.isBlank()) {
                        continue;
                    }
                    JsonNode node;
                    try {
                        node = JsonSupport.readTree(line);
                    } catch (RuntimeException ex) {
                        throw new LlmException.BadResponse("流式响应不是合法 JSON 行", ex);
                    }
                    if (node == null) {
                        continue;
                    }
                    if (node.path("error").isString() && !node.path("error").asString("").isBlank()) {
                        throw new LlmException.Unavailable("生成服务返回错误：" + brief(node.path("error").asString("")));
                    }
                    String delta = node.path("message").path("content").asString("");
                    if (!delta.isEmpty()) {
                        accumulated.append(delta);
                        if (accumulated.length() > maxChars) {
                            throw new LlmException.BadResponse(
                                    "流式生成结果超过上限 " + maxChars + " 字符（判失败，不截断冒充）");
                        }
                        chunks++;
                        emit(onDelta, delta);
                    }
                    if (node.path("done").asBoolean(false)) {
                        promptTokens = intOrNull(node.path("prompt_eval_count"));
                        completionTokens = intOrNull(node.path("eval_count"));
                        finishReason = finishReason(node, false);
                    }
                }
            }
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
            String text = accumulated.toString();
            if (text.isBlank()) {
                throw new LlmException.BadResponse("流式生成未返回任何文本");
            }
            log.info("流式生成完成 provider=ollama model={} inChars={} outChars={} chunks={} elapsedMs={} promptTokens={} evalTokens={}",
                    model, request.totalChars(), text.length(), chunks, elapsedMs, promptTokens, completionTokens);
            return new ChatResult(text, promptTokens, completionTokens, elapsedMs, modelRevision(), finishReason);
        } catch (java.util.concurrent.TimeoutException ex) {
            throw new LlmException.Timeout(
                    "流式生成超时（空闲超过 " + streamIdleTimeoutMs + "ms 或总时长 "
                            + Duration.ofMillis(timeoutMs).toSeconds() + "s）", ex);
        } catch (HttpTimeoutException ex) {
            throw new LlmException.Timeout(
                    "流式生成超时（" + Duration.ofMillis(timeoutMs).toSeconds() + "s）", ex);
        } catch (ConnectException ex) {
            throw new LlmException.Unavailable("生成服务连不上：" + baseUrl, ex);
        } catch (IOException ex) {
            throw new LlmException.Unavailable("流式生成请求失败：" + ex.getClass().getSimpleName(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LlmException.Unavailable("流式生成被中断", ex);
        }
    }

    /** 客户端断连等回调异常 → 独立的"流中断"语义（不能记成模型失败，也不能记成完成）。 */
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
        if (request.jsonSchema() != null && !request.jsonSchema().isBlank()) {
            payload.put("format", JsonSupport.fromJson(request.jsonSchema()));
        }
        payload.put("stream", stream);
        // num_ctx 与能力声明联动：上下文窗口由配置决定，不在请求里临时放大
        Map<String, Object> options = new LinkedHashMap<>(3);
        options.put("num_ctx", contextTokens);
        options.put("temperature", 0.2);
        // 输出上限：与云端 max_tokens 同口径，防止本地模型无限生成把超时当唯一闸门
        options.put("num_predict", maxOutputTokens);
        payload.put("options", options);
        return payload;
    }

    private HttpRequest buildRequest(String body, long timeoutMs) {
        try {
            return HttpRequest.newBuilder(URI.create(baseUrl + "/api/chat"))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException ex) {
            throw new LlmException.Unavailable("生成服务地址非法：" + baseUrl, ex);
        }
    }

    private void assertSuccess(int status, String body) {
        if (status == 404) {
            throw new LlmException.ModelNotFound(
                    "生成模型不存在：" + model + "（请先 ollama pull " + model + "）");
        }
        if (status >= 500) {
            throw new LlmException.Unavailable("生成服务返回 HTTP " + status);
        }
        if (status != 200) {
            throw new LlmException.Blocked("生成服务拒绝请求（HTTP " + status + "）："
                    + errorText(body));
        }
    }

    private static Integer intOrNull(JsonNode node) {
        return node != null && node.canConvertToInt() ? node.asInt() : null;
    }

    private static String finishReason(JsonNode root, boolean lengthSuspected) {
        String reason = root.path("done_reason").asString(null);
        if (reason != null && !reason.isBlank()) {
            return reason;
        }
        return lengthSuspected ? "length" : (root.path("done").asBoolean(false) ? "stop" : null);
    }

    private static String errorText(String body) {
        try {
            String error = JsonSupport.readTree(body).path("error").asString("");
            return brief(error);
        } catch (RuntimeException ex) {
            return "";
        }
    }

    private static String brief(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > 120 ? text.substring(0, 120) : text;
    }
}
