package com.wxxm.service.model;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 假生成 Provider（`T-P501` / `ADR-0073`；P5 二轮扩展云端装配与流式注入）。
 *
 * <p>与 `FakeScanProvider` / `HashingEmbeddingProvider` 同构：让单测与 E2E 不依赖
 * 真实模型也能跑通完整业务链（上下文组装 → 结构化解析 → 引用绑定 → answerType 判定）。
 *
 * <p><b>mode 闭集</b>：
 * <ul>
 *   <li>{@code ok}：返回引用上下文前两个标签的确定性结构化 JSON；</li>
 *   <li>{@code no-citations}：返回不带引用的回答（测 `unverified` 标记与 PARTIALLY 判定）；</li>
 *   <li>{@code insufficient}：返回 `evidenceSufficiency=insufficient`（测拒答第二层）；</li>
 *   <li>{@code bad-json}：返回坏 JSON 文本（测 GENERATION_FAILED 不伪装成功）；</li>
 *   <li>{@code offline}：抛 {@link LlmException.Unavailable}（测 503+4701）；</li>
 *   <li>{@code timeout}：抛 {@link LlmException.Timeout}（测 503+4702）；</li>
 *   <li>{@code stream-abort}：流式时先发一段再抛 {@link LlmException.StreamAborted}
 *       （测"中断不得记成完成"）。</li>
 * </ul>
 *
 * <p>同一套 fake 也用于<strong>云端 Provider 的装配测试</strong>：通过
 * {@link #FakeChatProvider(String, String, String, String, int)} 指定 providerId/modelId/kind，
 * 这样路由与降级可以在没有云端凭据的环境里被真实执行（但**不会被记为真实云端调用**）。
 */
public class FakeChatProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(FakeChatProvider.class);

    private final String providerId;
    private final String modelId;
    private final String providerKind;
    private final int timeoutMs;
    private volatile String mode;

    /** 本地假 Provider（`fake` / `fake-assistant` / LOCAL）。 */
    public FakeChatProvider(String mode) {
        this(mode, "fake", "fake-assistant", "LOCAL", 5_000);
    }

    /**
     * 完整构造（测试专用）。
     *
     * @param mode         失败注入模式
     * @param providerId   落库标识（如 `fake-cloud`）
     * @param modelId      模型标识
     * @param providerKind `LOCAL` / `CLOUD`
     * @param timeoutMs    默认超时
     */
    public FakeChatProvider(String mode, String providerId, String modelId, String providerKind, int timeoutMs) {
        this.mode = normalize(mode);
        this.providerId = providerId;
        this.modelId = modelId;
        this.providerKind = providerKind;
        this.timeoutMs = timeoutMs;
    }

    /**
     * 测试专用：运行期切换失败注入模式。
     *
     * <p>fake provider 只在 dev/test 装配（prod 启动失败），这个方法让 IT 能在
     * **同一个 Spring 上下文**里逐用例切换 ok/offline/timeout/bad-json 等行为，
     * 而不必每个模式起一个上下文。生产代码不调用它。
     */
    public void setMode(String mode) {
        this.mode = normalize(mode);
    }

    public String mode() {
        return mode;
    }

    private static String normalize(String mode) {
        return mode == null || mode.isBlank() ? "ok" : mode.trim().toLowerCase();
    }

    @Override
    public String providerId() {
        return providerId;
    }

    @Override
    public String modelId() {
        return modelId;
    }

    @Override
    public String providerKind() {
        return providerKind;
    }

    @Override
    public int defaultTimeoutMs() {
        return timeoutMs;
    }

    @Override
    public String modelRevision() {
        return "fake-revision-1";
    }

    @Override
    public LlmCapabilities capabilities() {
        return new LlmCapabilities(8192, true, true);
    }

    @Override
    public ChatResult generate(ChatRequest request) {
        if (request.messages().isEmpty()) {
            throw new LlmException.BadResponse("生成请求缺少消息");
        }
        log.info("fake 生成 provider={} mode={} messages={}", providerId, mode, request.messages().size());
        return switch (mode) {
            case "offline" -> throw new LlmException.Unavailable("fake：模拟生成服务不可用");
            case "timeout" -> throw new LlmException.Timeout("fake：模拟生成超时", null);
            case "bad-json" -> new ChatResult("{\"summary\": \"坏 JSON（缺尾巴", null, null, 5L, modelRevision(), "stop");
            case "no-citations" -> new ChatResult(NO_CITATIONS_JSON, 100, 60, 5L, modelRevision(), "stop");
            case "insufficient" -> new ChatResult(INSUFFICIENT_JSON, 100, 40, 5L, modelRevision(), "stop");
            default -> new ChatResult(okJson(request), 200, 120, 5L, modelRevision(), "stop");
        };
    }

    /**
     * 假流式：把同一段文本按固定宽度切片回调。
     *
     * <p>它**不**模拟 token 边界（fake 没有 tokenizer），只证明"增量链路与中断处理"；
     * 真实逐 token 由 Ollama / 云端 Provider 的流式实现承担。
     */
    @Override
    public ChatResult generateStream(ChatRequest request, Consumer<String> onDelta) {
        if (request.messages().isEmpty()) {
            throw new LlmException.BadResponse("生成请求缺少消息");
        }
        ChatResult full = generate(request);
        if ("stream-abort".equals(mode)) {
            emit(onDelta, full.text().substring(0, Math.min(40, full.text().length())));
            throw new LlmException.StreamAborted("fake：模拟流式连接中断", null);
        }
        String text = full.text();
        int step = 48;
        for (int offset = 0; offset < text.length(); offset += step) {
            emit(onDelta, text.substring(offset, Math.min(text.length(), offset + step)));
            if ("stream-slow".equals(mode)) {
                sleep(5);
            }
        }
        return full;
    }

    private static void emit(Consumer<String> onDelta, String chunk) {
        if (onDelta == null) {
            return;
        }
        try {
            onDelta.accept(chunk);
        } catch (RuntimeException ex) {
            throw new LlmException.StreamAborted("fake：流式输出被中断", ex);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** 从最后一条 user 消息里提取形如 K1/K2 的标签（与真实回答引用同一批候选）。 */
    private static List<String> extractLabels(ChatRequest request) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\bK\\d+\\b")
                .matcher(lastContent(request));
        List<String> labels = new ArrayList<>();
        while (matcher.find()) {
            if (!labels.contains(matcher.group())) {
                labels.add(matcher.group());
            }
        }
        return labels;
    }

    private static String lastContent(ChatRequest request) {
        String content = request.messages().get(request.messages().size() - 1).content();
        return content == null ? "" : content;
    }

    private static String okJson(ChatRequest request) {
        List<String> labels = extractLabels(request);
        String first = labels.isEmpty() ? "K1" : labels.get(0);
        String second = labels.size() > 1 ? labels.get(1) : first;
        boolean followUp = lastContent(request).contains("<对话历史>");
        String summary = followUp
                ? "模拟回答：结合上一轮结论，屏幕排线接触不良的可能性最大"
                : "模拟回答：屏幕排线接触不良导致显示异常";
        return """
                {"summary":"%s",
                "evidenceSufficiency":"sufficient",
                "possibleCauses":[{"text":"排线座松动","refs":["%s"]}],
                "inspectionSteps":[{"text":"断电后重压排线座并观察","refs":["%s"]}],
                "repairSuggestions":[{"text":"更换屏幕总成","refs":["%s","%s"]}],
                "warnings":[{"text":"拆屏前必须断开电池","refs":["%s"]}],
                "missingInformation":["设备是否进水"],
                "notes":"","confidence":"medium"}
                """.formatted(summary, first, second, first, second, first);
    }

    private static final String NO_CITATIONS_JSON = """
            {"summary":"模拟回答：显示排线接触不良的可能原因（无引用版本）",
            "evidenceSufficiency":"partial",
            "possibleCauses":[{"text":"排线松动","refs":[]}],
            "inspectionSteps":[{"text":"断电后重压排线座","refs":[]}],
            "repairSuggestions":[{"text":"更换屏幕总成","refs":[]}],
            "warnings":[{"text":"拆屏前必须断开电池","refs":[]}],
            "missingInformation":["设备进水史"],
            "notes":"","confidence":"medium"}
            """;

    private static final String INSUFFICIENT_JSON = """
            {"summary":"现有资料不足以判断该故障的具体原因",
            "evidenceSufficiency":"insufficient",
            "possibleCauses":[],"inspectionSteps":[],"repairSuggestions":[],
            "warnings":[{"text":"建议先核对机型专属手册","refs":[]}],
            "missingInformation":["该型号的官方维修手册","故障出现前的操作记录"],
            "notes":"","confidence":"low"}
            """;
}
