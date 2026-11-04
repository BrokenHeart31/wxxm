package com.wxxm.service.model;

import com.wxxm.common.JsonSupport;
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

/**
 * Ollama Chat 生成实现（`T-P501` / `ADR-0073`）。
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
 * <p><b>结构化输出</b>：Ollama 的 {@code format} 字段接受 JSON Schema，服务端做约束解码。
 * 小模型偶发越出 schema（多余字段 / 引号不规范）由调用方解析时兜底，不算本层失败。
 */
public class OllamaChatProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(OllamaChatProvider.class);

    /** 模型版本信息缓存时长（与 embedding 侧一致：digest 不会秒变）。 */
    private static final Duration REVISION_TTL = Duration.ofMinutes(10);

    private final String baseUrl;
    private final String model;
    private final int contextTokens;
    private final int defaultTimeoutMs;
    private final HttpClient http;

    private volatile String cachedRevision;
    private volatile long revisionFetchedAt;

    public OllamaChatProvider(String baseUrl, String model, int contextTokens, int defaultTimeoutMs) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.model = model;
        this.contextTokens = contextTokens;
        this.defaultTimeoutMs = defaultTimeoutMs;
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
        return new LlmCapabilities(contextTokens, true, false);
    }

    @Override
    public ChatResult generate(ChatRequest request) {
        if (request.messages().isEmpty()) {
            throw new LlmException.BadResponse("生成请求缺少消息");
        }
        long timeoutMs = request.timeoutMs() > 0 ? request.timeoutMs() : defaultTimeoutMs;
        int maxChars = request.maxChars() > 0 ? request.maxChars() : 16_000;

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
        payload.put("stream", false);
        // num_ctx 与能力声明联动：上下文窗口由配置决定，不在请求里临时放大
        Map<String, Object> options = new LinkedHashMap<>(2);
        options.put("num_ctx", contextTokens);
        options.put("temperature", 0.2);
        payload.put("options", options);

        HttpRequest httpRequest;
        String body = JsonSupport.toJson(payload);
        try {
            httpRequest = HttpRequest.newBuilder(URI.create(baseUrl + "/api/chat"))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException ex) {
            throw new LlmException.Unavailable("生成服务地址非法：" + baseUrl, ex);
        }

        long startedAt = System.nanoTime();
        try {
            HttpResponse<String> response = http.send(httpRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
            if (response.statusCode() == 404) {
                throw new LlmException.ModelNotFound(
                        "生成模型不存在：" + model + "（请先 ollama pull " + model + "）");
            }
            if (response.statusCode() >= 500) {
                throw new LlmException.Unavailable("生成服务返回 HTTP " + response.statusCode());
            }
            if (response.statusCode() != 200) {
                throw new LlmException.Blocked("生成服务拒绝请求（HTTP " + response.statusCode() + "）："
                        + errorText(response.body()));
            }
            JsonNode root = JsonSupport.readTree(response.body());
            String text = root.path("message").path("content").asString(null);
            if (text == null || text.isBlank()) {
                throw new LlmException.BadResponse("生成响应缺少 message.content");
            }
            if (text.length() > maxChars) {
                throw new LlmException.BadResponse(
                        "生成结果 " + text.length() + " 字符超过上限 " + maxChars + "（判失败，不截断冒充）");
            }
            Integer promptTokens = root.path("prompt_eval_count").canConvertToInt()
                    ? root.path("prompt_eval_count").asInt() : null;
            Integer completionTokens = root.path("eval_count").canConvertToInt()
                    ? root.path("eval_count").asInt() : null;
            log.info("生成完成 model={} messages={} inChars={} outChars={} elapsedMs={} promptTokens={} evalTokens={}",
                    model, request.messages().size(), request.totalChars(), text.length(), elapsedMs,
                    promptTokens, completionTokens);
            return new ChatResult(text, promptTokens, completionTokens, elapsedMs, modelRevision());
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

    private static String errorText(String body) {
        try {
            String error = JsonSupport.readTree(body).path("error").asString("");
            return error.length() > 120 ? error.substring(0, 120) : error;
        } catch (RuntimeException ex) {
            return "";
        }
    }
}
