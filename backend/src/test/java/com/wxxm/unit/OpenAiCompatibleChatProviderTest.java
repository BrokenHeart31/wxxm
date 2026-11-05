package com.wxxm.unit;

import com.sun.net.httpserver.HttpServer;
import com.wxxm.common.JsonSupport;
import com.wxxm.service.model.ChatMessage;
import com.wxxm.service.model.ChatRequest;
import com.wxxm.service.model.ChatResult;
import com.wxxm.service.model.LlmException;
import com.wxxm.service.model.OpenAiCompatibleChatProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 云端 Provider 契约测试（`T-P502` / `ADR-0074`）。
 *
 * <p><b>这是本地 HTTP 桩，不是真实云端调用</b>：验证协议解析、错误分类、结构化输出字段、
 * usage 诚实性、SSE 增量解析。真实云端调用需要凭据，本轮环境不存在，报告中如实标注"未做"。
 *
 * <p>覆盖的错误路径：401（凭据无效）/ 429（限流）/ 500（服务故障）/ 非 JSON / 内容策略。
 */
@DisplayName("OpenAI 兼容 Provider（本地 HTTP 桩）")
class OpenAiCompatibleChatProviderTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastRequestBody = new AtomicReference<>();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private OpenAiCompatibleChatProvider provider(int maxOutputTokens) {
        return new OpenAiCompatibleChatProvider(baseUrl, "it-model", "sk-test-secret", 32_000,
                5_000, maxOutputTokens, "json_schema", true, "openai-compatible");
    }

    private ChatRequest request() {
        return new ChatRequest(List.of(ChatMessage.system("系统"), ChatMessage.user("用户")),
                "{\"type\":\"object\"}", 16_000, 5_000);
    }

    private void respond(int status, String body) {
        server.createContext("/v1/chat/completions", exchange -> {
            lastRequestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    @Test
    @DisplayName("成功：解析 content/usage/finish_reason，并发送 response_format 与凭据头")
    void shouldParseSuccessAndSendStructuredOutput() throws Exception {
        respond(200, """
                {"model":"it-model-2026-01-01","choices":[{"message":{"content":"{\\"ok\\":true}"},
                "finish_reason":"stop"}],
                "usage":{"prompt_tokens":123,"completion_tokens":45}}
                """);
        ChatResult result = provider(800).generate(request());

        assertThat(result.text()).isEqualTo("{\"ok\":true}");
        assertThat(result.promptTokens()).isEqualTo(123);
        assertThat(result.completionTokens()).isEqualTo(45);
        assertThat(result.finishReason()).isEqualTo("stop");
        assertThat(result.modelRevision()).isEqualTo("it-model-2026-01-01");

        JsonNode sent = JsonSupport.readTree(lastRequestBody.get());
        assertThat(sent.path("model").asString()).isEqualTo("it-model");
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(800);
        assertThat(sent.path("stream").asBoolean()).isFalse();
        assertThat(sent.path("response_format").path("type").asString()).isEqualTo("json_schema");
        assertThat(sent.path("response_format").path("json_schema").path("strict").asBoolean()).isTrue();
        assertThat(lastAuthorization.get()).isEqualTo("Bearer sk-test-secret");
    }

    @Test
    @DisplayName("usage 缺失 → token 为 null（不估算冒充），finish_reason=length 可被识别")
    void shouldNotFabricateUsage() {
        respond(200, """
                {"choices":[{"message":{"content":"{}"},"finish_reason":"length"}]}
                """);
        ChatResult result = provider(800).generate(request());
        assertThat(result.promptTokens()).isNull();
        assertThat(result.completionTokens()).isNull();
        assertThat(result.truncated()).isTrue();
    }

    @Test
    @DisplayName("401 → Blocked，且异常消息不含凭据")
    void shouldMap401ToBlockedWithoutLeakingKey() {
        respond(401, "{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"invalid_api_key\"}}");
        assertThatThrownBy(() -> provider(800).generate(request()))
                .isInstanceOf(LlmException.Blocked.class)
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("sk-test-secret"));
    }

    @Test
    @DisplayName("429 → Unavailable（可重试）；500 → Unavailable")
    void shouldMapRateLimitAndServerError() throws Exception {
        respond(429, "{\"error\":{\"type\":\"rate_limit_exceeded\"}}");
        assertThatThrownBy(() -> provider(800).generate(request()))
                .isInstanceOf(LlmException.Unavailable.class);
        stop();
        start();
        respond(500, "{\"error\":{\"type\":\"server_error\"}}");
        assertThatThrownBy(() -> provider(800).generate(request()))
                .isInstanceOf(LlmException.Unavailable.class);
    }

    @Test
    @DisplayName("非 JSON 响应 → BadResponse（不返回空文本冒充成功）")
    void shouldRejectMalformedBody() {
        respond(200, "<html>gateway</html>");
        assertThatThrownBy(() -> provider(800).generate(request()))
                .isInstanceOf(LlmException.BadResponse.class);
    }

    @Test
    @DisplayName("content_filter 且无内容 → Blocked（内容策略，不重试）")
    void shouldMapContentFilter() {
        respond(200, """
                {"choices":[{"message":{"content":""},"finish_reason":"content_filter"}]}
                """);
        assertThatThrownBy(() -> provider(800).generate(request()))
                .isInstanceOf(LlmException.Blocked.class);
    }

    @Test
    @DisplayName("真流式：逐段 SSE 增量 + 末尾 usage；不伪造 token")
    void shouldStreamDeltas() {
        String sse = """
                data: {"model":"it-model-2026-01-01","choices":[{"delta":{"content":"{\\"a\\":"}}]}

                data: {"choices":[{"delta":{"content":"1}"},"finish_reason":null}]}

                data: {"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":2}}

                data: [DONE]

                """;
        respond(200, sse);
        List<String> deltas = new ArrayList<>();
        ChatResult result = provider(800).generateStream(request(), deltas::add);

        assertThat(deltas).containsExactly("{\"a\":", "1}");
        assertThat(result.text()).isEqualTo("{\"a\":1}");
        assertThat(result.promptTokens()).isEqualTo(10);
        assertThat(result.completionTokens()).isEqualTo(2);
        assertThat(result.modelRevision()).isEqualTo("it-model-2026-01-01");
    }

    @Test
    @DisplayName("未配置 key → Unavailable（不发起请求）")
    void shouldFailFastWhenNotConfigured() {
        OpenAiCompatibleChatProvider unconfigured = new OpenAiCompatibleChatProvider(
                "", "m", "", 1000, 1000, 100, "none", false, "openai-compatible");
        assertThat(unconfigured.configured()).isFalse();
        assertThatThrownBy(() -> unconfigured.generate(request()))
                .isInstanceOf(LlmException.Unavailable.class);
    }
}
