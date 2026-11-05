package com.wxxm.unit;

import com.wxxm.service.model.ChatMessage;
import com.wxxm.service.model.ChatRequest;
import com.wxxm.service.model.FakeChatProvider;
import com.wxxm.service.model.LlmException;
import com.wxxm.service.model.LlmProvider;
import com.wxxm.service.model.OllamaChatProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 生成 Provider 单测（`T-P501` / `ADR-0073` §3）。
 *
 * <p>重点：**模型不可用必须抛明确异常**（连不上 → Unavailable；不能假装生成成功），
 * 以及 FakeProvider 的六种失败注入语义正确（IT/E2E 依赖这些行为）。
 */
@DisplayName("P5 LlmProvider")
class LlmProviderTest {

    private static ChatRequest request(String schema) {
        return new ChatRequest(List.of(ChatMessage.system("s"), ChatMessage.user("u")), schema, 16000, 2000);
    }

    @Test
    @DisplayName("Ollama 服务连不上 → Unavailable（不是返回空文本）")
    void ollamaOfflineThrowsUnavailable() {
        // 55999：大概率空闲端口，连接被拒
        OllamaChatProvider provider = new OllamaChatProvider("http://127.0.0.1:55999", "test-model", 4096, 2000);
        assertThatThrownBy(() -> provider.generate(request(null)))
                .isInstanceOf(LlmException.Unavailable.class);
    }

    @Test
    @DisplayName("Ollama 能力如实上报：支持结构化输出；P5 二轮起支持真流式")
    void ollamaCapabilitiesHonest() {
        OllamaChatProvider provider = new OllamaChatProvider("http://127.0.0.1:11434", "m", 8192, 1000);
        assertThat(provider.capabilities().structuredOutput()).isTrue();
        // P5 一轮未实现流式时这里断言 false；二轮实现了 NDJSON 真流式，如实改为 true。
        assertThat(provider.capabilities().streaming()).isTrue();
        assertThat(provider.capabilities().contextTokens()).isEqualTo(8192);
        assertThat(provider.providerId()).isEqualTo("ollama");
    }

    @Test
    @DisplayName("Fake ok 模式：输出引用上下文真实标签的合法 JSON")
    void fakeOkProducesValidJsonWithRealLabels() {
        FakeChatProvider provider = new FakeChatProvider("ok");
        ChatRequest req = new ChatRequest(List.of(ChatMessage.user("背景 <知识片段 K3> x </知识片段>")), null, 16000, 2000);
        String text = provider.generate(req).text();
        assertThat(text).contains("\"refs\":[\"K3\"]");
        // 合法 JSON
        com.wxxm.common.JsonSupport.readTree(text);
    }

    @Test
    @DisplayName("Fake 失败注入闭集：offline/timeout/bad-json 语义正确")
    void fakeFailureModes() {
        assertThatThrownBy(() -> new FakeChatProvider("offline").generate(request(null)))
                .isInstanceOf(LlmException.Unavailable.class);
        assertThatThrownBy(() -> new FakeChatProvider("timeout").generate(request(null)))
                .isInstanceOf(LlmException.Timeout.class);
        String badJson = new FakeChatProvider("bad-json").generate(request(null)).text();
        assertThatThrownBy(() -> com.wxxm.common.JsonSupport.readTree(badJson))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("Fake no-citations/insufficient 模式输出对应结构（E2E 状态判定依赖）")
    void fakeScenarioModes() {
        String noCitations = new FakeChatProvider("no-citations").generate(request(null)).text();
        assertThat(noCitations).contains("\"evidenceSufficiency\":\"partial\"");
        String insufficient = new FakeChatProvider("insufficient").generate(request(null)).text();
        assertThat(insufficient).contains("\"evidenceSufficiency\":\"insufficient\"");
    }

    @Test
    @DisplayName("空消息请求被拒绝（BadResponse）")
    void emptyMessagesRejected() {
        LlmProvider provider = new FakeChatProvider("ok");
        assertThatThrownBy(() -> provider.generate(new ChatRequest(List.of(), null, 1000, 1000)))
                .isInstanceOf(LlmException.BadResponse.class);
    }
}
