package com.wxxm.service.knowledge.embed;

import com.wxxm.common.JsonSupport;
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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ollama Embedding 实现（`T-P403`）。
 *
 * <p>走 Ollama 的 `POST /api/embeddings`（单条 `prompt` → `embedding`）。选它而不是 OpenAI 兼容
 * `/v1/embeddings`：本项目当前只接本地 Ollama（`ADR-0004` 的"零外发"边界），
 * 云端 embedding 属于 P5 的模型接入层，不在本轮。
 *
 * <p>维度必须与配置一致：Ollama 不同模型维度不同（`nomic-embed-text`=768、`bge-m3`=1024、
 * `mxbai`=1024）。维度不符**直接失败**，绝不做截断/补零——那会把两个模型空间混在一起。
 *
 * <p>超时：连接 3s、请求 30s（可配）。任何 IO/HTTP 失败都转成
 * {@link EmbeddingException.Unavailable} 或 {@link EmbeddingException.Timeout}，
 * 由上层把文档置为"索引失败"并保留原因。
 */
public class OllamaEmbeddingProvider implements EmbeddingProvider {

    private final String baseUrl;
    private final String model;
    private final int dimension;
    private final Duration timeout;
    private final HttpClient http;

    public OllamaEmbeddingProvider(String baseUrl, String model, int dimension, Duration timeout) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.model = model;
        this.dimension = dimension;
        this.timeout = timeout;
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

    @Override
    public float[] embed(String text) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("prompt", truncate(text));
        String body = JsonSupport.toJson(payload);
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/embeddings"))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException ex) {
            throw new EmbeddingException.Unavailable("embedding 地址非法：" + baseUrl, ex);
        }
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException ex) {
            throw new EmbeddingException.Timeout("embedding 请求超时（" + timeout.toSeconds() + "s）", ex);
        } catch (ConnectException ex) {
            throw new EmbeddingException.Unavailable("embedding 服务连不上：" + baseUrl, ex);
        } catch (IOException ex) {
            throw new EmbeddingException.Unavailable("embedding 请求失败：" + ex.getClass().getSimpleName(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new EmbeddingException.Unavailable("embedding 请求被中断", ex);
        }
        if (response.statusCode() != 200) {
            throw new EmbeddingException.Unavailable("embedding 服务返回 HTTP " + response.statusCode());
        }
        return parse(response.body());
    }

    private float[] parse(String body) {
        JsonNode root = JsonSupport.readTree(body);
        JsonNode vector = root.path("embedding");
        if (!vector.isArray() || vector.isEmpty()) {
            throw new EmbeddingException.BadResponse("embedding 响应缺少向量");
        }
        if (vector.size() != dimension) {
            throw new EmbeddingException.DimensionMismatch(
                    "embedding 维度 " + vector.size() + " 与索引维度 " + dimension + " 不一致：换模型必须重建索引");
        }
        float[] values = new float[dimension];
        for (int i = 0; i < dimension; i++) {
            values[i] = (float) vector.get(i).asDouble();
        }
        EmbeddingVector.normalize(values);
        return values;
    }

    /** 模型上下文有限：超长文本截断到 6000 字符（约 4000 token），并保留开头语义。 */
    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 6000 ? text : text.substring(0, 6000);
    }
}
