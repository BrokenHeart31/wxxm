package com.wxxm.service.knowledge.embed;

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
 * Ollama Embedding 实现（`T-P403`；二轮改为批量 `/api/embed`）。
 *
 * <p><b>为什么从 `/api/embeddings` 换到 `/api/embed`</b>：前者一次只能算一条（`prompt`），
 * 一篇 300 块的文档要 300 次 HTTP 往返；后者接受 `input: [...]` 并返回 `embeddings: [[...]]`，
 * 一次算一批。检索与导入走同一个实现，批量能力只影响吞吐，不影响向量口径。
 *
 * <p><b>维度纪律</b>：配置维度必须与响应逐条一致。不一致**直接失败**，绝不截断/补零——
 * 那会把两个模型空间混进同一个索引，而余弦仍然"算得出数"，是最难发现的一类数据污染。
 * 数值必须有限（NaN/Infinity 一律 {@link EmbeddingException.BadResponse}）。
 *
 * <p><b>重试边界</b>：只对"服务暂时不可用/超时"重试（幂等，重算一遍没有副作用）；
 * 模型不存在、维度不符、响应非法**不重试**——那些重试一万次也是同一个结果。
 *
 * <p><b>日志</b>：只记模型、条数、耗时、维度、重试次数；**不记文本内容**，也不记请求体。
 */
public class OllamaEmbeddingProvider implements EmbeddingProvider {

    private static final Logger log = LoggerFactory.getLogger(OllamaEmbeddingProvider.class);

    /** 单条文本上限字符数（BGE-M3 上下文 8192 token，中文约 6000 字足够）。 */
    private static final int MAX_TEXT_CHARS = 6000;
    /** 版本信息的缓存时长：模型 digest 不会秒变，每次索引都查一遍是浪费。 */
    private static final Duration REVISION_TTL = Duration.ofMinutes(10);

    private final String baseUrl;
    private final String model;
    private final int dimension;
    private final Duration timeout;
    private final int maxRetries;
    private final HttpClient http;

    private volatile String cachedRevision;
    private volatile long revisionFetchedAt;

    public OllamaEmbeddingProvider(String baseUrl, String model, int dimension, Duration timeout) {
        this(baseUrl, model, dimension, timeout, 1);
    }

    public OllamaEmbeddingProvider(String baseUrl, String model, int dimension, Duration timeout,
                                   int maxRetries) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.model = model;
        this.dimension = dimension;
        this.timeout = timeout;
        this.maxRetries = Math.max(0, maxRetries);
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Override
    public String modelId() {
        return "ollama:" + model;
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public boolean semantic() {
        return true;
    }

    /**
     * 模型构建标识（Ollama `/api/tags` 的 `digest`）。
     *
     * <p>取不到时返回 null 并只告警一次：索引不应该因为"查不到版本号"而失败，
     * 但状态接口会把 null 呈现为"版本未知"，避免被误读成"已验证"。
     */
    @Override
    public String revision() {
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
            JsonNode models = JsonSupport.readTree(response.body()).path("models");
            String found = null;
            for (JsonNode node : models) {
                String name = node.path("name").asString("");
                String tag = node.path("model").asString("");
                if (matches(name) || matches(tag)) {
                    found = node.path("digest").asString(null);
                    break;
                }
            }
            if (found != null) {
                cachedRevision = found;
                revisionFetchedAt = now;
            }
            return found;
        } catch (IOException | RuntimeException ex) {
            log.debug("读取 ollama 模型版本失败（不影响索引）：{}", ex.getClass().getSimpleName());
            return cachedRevision;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return cachedRevision;
        }
    }

    private boolean matches(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        return name.equals(model) || name.equals(model + ":latest")
                || name.startsWith(model + ":");
    }

    @Override
    public float[] embed(String text) {
        return embedBatch(List.of(text == null ? "" : text), 1).get(0);
    }

    /**
     * 真批量向量化（一次 HTTP 往返算一批）。
     *
     * <p>批次失败时整批重试；不做"部分成功"处理——让上层把整篇文档标为索引失败，
     * 比写入半篇向量更安全（半篇索引会让人以为检索"漏了内容"）。
     */
    @Override
    public List<float[]> embedBatch(List<String> texts, int maxBatch) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        int batch = maxBatch <= 0 ? 16 : maxBatch;
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += batch) {
            int end = Math.min(texts.size(), start + batch);
            vectors.addAll(requestBatch(texts.subList(start, end)));
        }
        return vectors;
    }

    private List<float[]> requestBatch(List<String> batch) {
        List<String> inputs = new ArrayList<>(batch.size());
        for (String text : batch) {
            inputs.add(truncate(text));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("input", inputs);
        // 超长截断由我们自己做（可解释），但仍显式告诉服务端允许截断，避免 400
        payload.put("truncate", true);
        String body = JsonSupport.toJson(payload);

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/embed"))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException ex) {
            throw new EmbeddingException.Unavailable("embedding 地址非法：" + baseUrl, ex);
        }

        for (int attempt = 0; ; attempt++) {
            long startedAt = System.nanoTime();
            try {
                HttpResponse<String> response = http.send(request,
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
                if (response.statusCode() == 404) {
                    throw new EmbeddingException.ModelNotFound(
                            "embedding 模型不存在：" + model + "（请先 ollama pull " + model + "）");
                }
                if (response.statusCode() != 200) {
                    // 4xx 是请求问题，重试无意义；5xx 视为服务暂不可用
                    if (response.statusCode() >= 500) {
                        throw new EmbeddingException.Unavailable(
                                "embedding 服务返回 HTTP " + response.statusCode());
                    }
                    throw new EmbeddingException.BadResponse(
                            "embedding 服务拒绝请求（HTTP " + response.statusCode() + "）："
                                    + errorText(response.body()));
                }
                List<float[]> vectors = parse(response.body(), inputs.size());
                log.info("embedding 批量完成 model={} count={} dim={} elapsedMs={} attempt={}",
                        model, inputs.size(), dimension, elapsedMs, attempt);
                return vectors;
            } catch (EmbeddingException.Timeout | EmbeddingException.Unavailable ex) {
                if (attempt >= maxRetries) {
                    throw ex;
                }
                log.warn("embedding 调用失败将重试 model={} attempt={} reason={}",
                        model, attempt + 1, ex.getMessage());
                sleepBackoff(attempt);
            } catch (HttpTimeoutException ex) {
                if (attempt >= maxRetries) {
                    throw new EmbeddingException.Timeout(
                            "embedding 请求超时（" + timeout.toSeconds() + "s）", ex);
                }
                log.warn("embedding 超时将重试 model={} attempt={}", model, attempt + 1);
                sleepBackoff(attempt);
            } catch (ConnectException ex) {
                throw new EmbeddingException.Unavailable("embedding 服务连不上：" + baseUrl, ex);
            } catch (IOException ex) {
                throw new EmbeddingException.Unavailable(
                        "embedding 请求失败：" + ex.getClass().getSimpleName(), ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new EmbeddingException.Unavailable("embedding 请求被中断", ex);
            }
        }
    }

    private static void sleepBackoff(int attempt) {
        try {
            Thread.sleep(200L * (attempt + 1));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new EmbeddingException.Unavailable("embedding 重试等待被中断", ex);
        }
    }

    private List<float[]> parse(String body, int expectedCount) {
        JsonNode root = JsonSupport.readTree(body);
        JsonNode vectors = root.path("embeddings");
        if (!vectors.isArray() || vectors.isEmpty()) {
            throw new EmbeddingException.BadResponse("embedding 响应缺少 embeddings 数组");
        }
        if (vectors.size() != expectedCount) {
            throw new EmbeddingException.BadResponse(
                    "embedding 数量 " + vectors.size() + " 与输入 " + expectedCount + " 不一致");
        }
        List<float[]> result = new ArrayList<>(expectedCount);
        for (int i = 0; i < vectors.size(); i++) {
            JsonNode vector = vectors.get(i);
            if (!vector.isArray() || vector.isEmpty()) {
                throw new EmbeddingException.BadResponse("第 " + (i + 1) + " 条向量为空");
            }
            if (vector.size() != dimension) {
                throw new EmbeddingException.DimensionMismatch(
                        "embedding 维度 " + vector.size() + " 与索引维度 " + dimension
                                + " 不一致：换模型必须重建索引（ADR-0070）");
            }
            float[] values = new float[dimension];
            for (int j = 0; j < dimension; j++) {
                double value = vector.get(j).asDouble();
                if (!Double.isFinite(value)) {
                    throw new EmbeddingException.BadResponse(
                            "第 " + (i + 1) + " 条向量含非法数值（NaN/Infinity）");
                }
                values[j] = (float) value;
            }
            double norm = EmbeddingVector.normalize(values);
            if (!(norm > 0) || !Double.isFinite(norm)) {
                throw new EmbeddingException.BadResponse("第 " + (i + 1) + " 条向量范数为 0");
            }
            result.add(values);
        }
        return result;
    }

    private static String errorText(String body) {
        try {
            JsonNode root = JsonSupport.readTree(body);
            String error = root.path("error").asString("");
            return error.length() > 120 ? error.substring(0, 120) : error;
        } catch (RuntimeException ex) {
            return "";
        }
    }

    /** 模型上下文有限：超长文本截断到 6000 字符（约 4000 token），并保留开头语义。 */
    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_TEXT_CHARS ? text : text.substring(0, MAX_TEXT_CHARS);
    }
}
