package com.wxxm.it.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 云端 Provider 的测试用 HTTP stub（`P5 四轮`）。
 *
 * <p>真的起一个 `com.sun.net.httpserver`，接住 {@code OpenAiCompatibleChatProvider}
 * 用 `HttpClient` 发出来的请求——**不是 mock**。可以按需延迟（放大并发窗口）
 * 或返回 4xx（验证预留释放）。
 */
public final class TestCloudStub {

    private final HttpServer server;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final AtomicInteger calls = new AtomicInteger();
    private volatile long delayMs;
    private volatile int errorStatus;

    private TestCloudStub(HttpServer server) {
        this.server = server;
    }

    /** 起一个监听随机端口的 stub。 */
    public static TestCloudStub start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        TestCloudStub stub = new TestCloudStub(server);
        server.createContext("/v1/chat/completions", stub::handle);
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
        server.start();
        return stub;
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port() + "/v1";
    }

    public void delay(long millis) {
        this.delayMs = millis;
    }

    public void failWith(int status) {
        this.errorStatus = status;
    }

    public int calls() {
        return calls.get();
    }

    public List<String> bodies() {
        return Collections.unmodifiableList(bodies);
    }

    public void reset() {
        bodies.clear();
        calls.set(0);
        delayMs = 0;
        errorStatus = 0;
    }

    public void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        bodies.add(body);
        calls.incrementAndGet();
        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        if (errorStatus > 0) {
            byte[] error = "{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"stub_reject\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(errorStatus, error.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(error);
            }
            return;
        }
        String answer = """
                {"summary":"屏幕竖线多为排线接触不良，建议断电重压排线座。",
                 "evidenceSufficiency":"sufficient",
                 "possibleCauses":[{"text":"排线接触不良","refs":["K1"]}],
                 "inspectionSteps":[{"text":"断电后重压排线座并复测","refs":["K1"]}],
                 "repairSuggestions":[{"text":"更换屏幕总成后检查亮点","refs":["K1"]}],
                 "warnings":[],"missingInformation":[],"notes":"","confidence":"medium"}
                """;
        String payload = com.wxxm.common.JsonSupport.toJson(Map.of(
                "id", "stub", "object", "chat.completion", "model", "stub-model-2026",
                "choices", List.of(Map.of("index", 0,
                        "message", Map.of("role", "assistant", "content", answer),
                        "finish_reason", "stop")),
                "usage", Map.of("prompt_tokens", 100, "completion_tokens", 50)));
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
