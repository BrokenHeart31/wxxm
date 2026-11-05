package com.wxxm.unit;

import com.sun.net.httpserver.HttpServer;
import com.wxxm.common.JsonSupport;
import com.wxxm.service.model.ChatMessage;
import com.wxxm.service.model.ChatRequest;
import com.wxxm.service.model.OllamaChatProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 本地 Provider 的**输出上限契约**（`T-P503` / `ADR-0074`）。
 *
 * <p>P5 二轮前本地生成只靠"超时 + 响应字符上限"兜底，没有把输出预算下推给模型，
 * 与云端 {@code max_tokens} 口径不一致。这里用本地 HTTP 桩捕获真实请求体，
 * 固定 {@code options.num_predict} 的可配置性与旧构造器默认值。
 *
 * <p><b>不是真实 Ollama 调用</b>：真实模型由 `AssistantLiveIT` / `assistant-live-test.sh` 承担。
 */
@DisplayName("Ollama 输出上限下推（本地 HTTP 桩）")
class OllamaChatProviderOutputLimitTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastRequestBody = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            lastRequestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = ("{\"message\":{\"role\":\"assistant\",\"content\":\"ok\"},\"done\":true,"
                    + "\"prompt_eval_count\":10,\"eval_count\":5}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/api/tags", exchange -> {
            byte[] body = "{\"models\":[{\"name\":\"m\",\"digest\":\"sha256:stub\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static ChatRequest request() {
        return new ChatRequest(List.of(ChatMessage.user("u")), null, 16_000, 5_000);
    }

    @Test
    @DisplayName("配置值下推为 options.num_predict，且与 num_ctx 同时生效")
    void configuredLimitIsPushedDown() {
        new OllamaChatProvider(baseUrl, "m", 8192, 5_000, 777).generate(request());
        JsonNode options = JsonSupport.readTree(lastRequestBody.get()).path("options");
        assertThat(options.path("num_predict").asInt()).isEqualTo(777);
        assertThat(options.path("num_ctx").asInt()).isEqualTo(8192);
    }

    @Test
    @DisplayName("旧四参构造器保持默认 1200，不破坏既有测试与调用方")
    void legacyConstructorKeepsDefault() {
        new OllamaChatProvider(baseUrl, "m", 4096, 5_000).generate(request());
        JsonNode options = JsonSupport.readTree(lastRequestBody.get()).path("options");
        assertThat(options.path("num_predict").asInt()).isEqualTo(1200);
        assertThat(options.path("num_ctx").asInt()).isEqualTo(4096);
    }
}
