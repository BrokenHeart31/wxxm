package com.wxxm.service.model;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * 假生成 Provider（`T-P501` / `ADR-0073`；仅开发与测试，prod 启动失败）。
 *
 * <p>与 `FakeScanProvider` / `HashingEmbeddingProvider` 同构：让单测与 E2E 不依赖
 * 真实模型也能跑通完整业务链（上下文组装 → 结构化解析 → 引用绑定 → answerType 判定）。
 *
 * <p><b>mode 闭集</b>（`wxxm.assistant.fake.mode`）：
 * <ul>
 *   <li>{@code ok}：返回引用上下文前两个标签的确定性结构化 JSON；</li>
 *   <li>{@code no-citations}：返回不带引用的回答（测 `unverified` 标记与 PARTIALLY 判定）；</li>
 *   <li>{@code insufficient}：返回 `evidenceSufficiency=insufficient`（测拒答第二层）；</li>
 *   <li>{@code bad-json}：返回坏 JSON 文本（测 GENERATION_FAILED 不伪装成功）；</li>
 *   <li>{@code offline}：抛 {@link LlmException.Unavailable}（测 503+4701）；</li>
 *   <li>{@code timeout}：抛 {@link LlmException.Timeout}（测 503+4702）。</li>
 * </ul>
 */
public class FakeChatProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(FakeChatProvider.class);

    private volatile String mode;

    public FakeChatProvider(String mode) {
        this.mode = mode == null || mode.isBlank() ? "ok" : mode.trim().toLowerCase();
    }

    /**
     * 测试专用：运行期切换失败注入模式。
     *
     * <p>fake provider 只在 dev/test 装配（prod 启动失败），这个方法让 IT 能在
     * **同一个 Spring 上下文**里逐用例切换 ok/offline/timeout/bad-json 等行为，
     * 而不必每个模式起一个上下文。生产代码不调用它。
     */
    public void setMode(String mode) {
        this.mode = mode == null || mode.isBlank() ? "ok" : mode.trim().toLowerCase();
    }

    @Override
    public String providerId() {
        return "fake";
    }

    @Override
    public String modelId() {
        return "fake-assistant";
    }

    @Override
    public String modelRevision() {
        return "fake-revision-1";
    }

    @Override
    public LlmCapabilities capabilities() {
        return new LlmCapabilities(8192, true, false);
    }

    @Override
    public ChatResult generate(ChatRequest request) {
        if (request.messages().isEmpty()) {
            throw new LlmException.BadResponse("生成请求缺少消息");
        }
        log.info("fake 生成 provider mode={} messages={}", mode, request.messages().size());
        // 从上下文里提取 K 标签，构造"引用真实候选"的假回答
        List<String> labels = extractLabels(request);
        String first = labels.isEmpty() ? "K1" : labels.get(0);
        String second = labels.size() > 1 ? labels.get(1) : first;
        switch (mode) {
            case "offline" -> throw new LlmException.Unavailable("fake：模拟生成服务不可用");
            case "timeout" -> throw new LlmException.Timeout("fake：模拟生成超时", null);
            case "bad-json" -> {
                return new ChatResult("{\"summary\": \"坏 JSON（缺尾巴", null, null, 5L, modelRevision());
            }
            case "no-citations" -> {
                return new ChatResult("""
                        {"summary":"模拟回答：显示排线接触不良的可能原因（无引用版本）",
                        "evidenceSufficiency":"partial",
                        "possibleCauses":[{"text":"排线松动","refs":[]}],
                        "inspectionSteps":[{"text":"断电后重压排线座","refs":[]}],
                        "repairSuggestions":[{"text":"更换屏幕总成","refs":[]}],
                        "warnings":[{"text":"拆屏前必须断开电池","refs":[]}],
                        "missingInformation":["设备进水史"],
                        "notes":"","confidence":"medium"}
                        """, 100, 60, 5L, modelRevision());
            }
            case "insufficient" -> {
                return new ChatResult("""
                        {"summary":"现有资料不足以判断该故障的具体原因",
                        "evidenceSufficiency":"insufficient",
                        "possibleCauses":[],"inspectionSteps":[],"repairSuggestions":[],
                        "warnings":[{"text":"建议先核对机型专属手册","refs":[]}],
                        "missingInformation":["该型号的官方维修手册","故障出现前的操作记录"],
                        "notes":"","confidence":"low"}
                        """, 100, 40, 5L, modelRevision());
            }
            default -> {
                return new ChatResult("""
                        {"summary":"模拟回答：屏幕排线接触不良导致显示异常",
                        "evidenceSufficiency":"sufficient",
                        "possibleCauses":[{"text":"排线座松动","refs":["%s"]}],
                        "inspectionSteps":[{"text":"断电后重压排线座并观察","refs":["%s"]}],
                        "repairSuggestions":[{"text":"更换屏幕总成","refs":["%s","%s"]}],
                        "warnings":[{"text":"拆屏前必须断开电池","refs":["%s"]}],
                        "missingInformation":["设备是否进水"],
                        "notes":"","confidence":"medium"}
                        """.formatted(first, second, first, second, first), 200, 120, 5L, modelRevision());
            }
        }
    }

    /** 从最后一条 user 消息里提取形如 K1/K2 的标签（与真实回答引用同一批候选）。 */
    private static List<String> extractLabels(ChatRequest request) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\bK\\d+\\b")
                .matcher(request.messages().get(request.messages().size() - 1).content() == null
                        ? "" : request.messages().get(request.messages().size() - 1).content());
        List<String> labels = new java.util.ArrayList<>();
        while (matcher.find()) {
            if (!labels.contains(matcher.group())) {
                labels.add(matcher.group());
            }
        }
        return labels;
    }
}
