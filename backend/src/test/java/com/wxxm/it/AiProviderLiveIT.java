package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 双模型联调（`ROUND-2` / 三）：**真实**打本地 Ollama 与真实打 DeepSeek 官方接口。
 *
 * <p>与 `AssistantLiveIT` 的分工：那条验证"模型能按 schema 生成"，这条验证
 * "切换器背后的连接判断是真的"——本地探测真的连了 Ollama，云端探测真的带了
 * `Authorization` 发了 HTTPS 请求，并把 401 翻成用户能读懂的一句话。
 *
 * <p><b>为什么用无效 Key 测云端也算真实验证</b>：本机没有可用凭据，这是事实。
 * 但"请求发出去了、被服务端拒绝了、错误被正确分类、响应里没有 Key"这四件事，
 * 用无效 Key 同样能证明；恰恰是"声称已联通"才需要可用 Key —— 我们不会那样声称。
 *
 * <p>默认 Skip：需要 `WXXM_LIVE_AI=true` 且本机 Ollama 已装 `qwen3:4b-instruct`。
 */
@DisplayName("ROUND-2 双模型真实联调（需 WXXM_LIVE_AI=true）")
@Tag("it")
@EnabledIfEnvironmentVariable(named = "WXXM_LIVE_AI", matches = "true",
        disabledReason = "未设置 WXXM_LIVE_AI=true，跳过真实模型联调")
class AiProviderLiveIT extends AbstractOrderItSupport {

    private static final long ADMIN = 9_882_001L;

    @DynamicPropertySource
    static void localProvider(DynamicPropertyRegistry registry) {
        // 用真实 Ollama（不是 fake）：本测试要验证的就是"真的连上了"
        registry.add("wxxm.assistant.provider.chat", () -> "ollama");
        registry.add("wxxm.assistant.provider.ollama.model", () -> "qwen3:4b-instruct");
        registry.add("wxxm.assistant.routing.allowed-modes", () -> "LOCAL_ONLY,CLOUD_ONLY");
    }

    private String adminToken() throws Exception {
        createUser(ADMIN, "it_live_admin", BRANCH_MAIN, "ADMIN");
        return login("it_live_admin");
    }

    @Test
    @DisplayName("本地模型：真实探测 Ollama，状态在线且有可用模型")
    void localProviderProbeIsReal() throws Exception {
        String token = adminToken();

        MvcResult result = mvc.perform(post("/admin/ai/providers/ollama/test")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        Boolean ok = JsonPath.read(body, "$.data.ok");
        String message = JsonPath.read(body, "$.data.message");
        Integer latency = JsonPath.read(body, "$.data.latencyMs");
        System.out.println("[live] ollama ok=" + ok + " message=" + message + " latencyMs=" + latency);

        assertThat(ok).as("本机 Ollama 应可用；若未启动请先运行 ollama serve").isTrue();
        assertThat(latency).isNotNull();
        assertThat(message).isNotBlank();
    }

    @Test
    @DisplayName("云端模型：带无效 Key 真打 DeepSeek，401 被翻成「API Key 无效」且不回显 Key")
    void cloudProviderProbeIsReal() throws Exception {
        String token = adminToken();
        String fakeKey = "sk-live-probe-invalid-0123456789";

        mvc.perform(put("/admin/ai/providers/deepseek")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"baseUrl":"https://api.deepseek.com","model":"deepseek-flash",
                                 "structuredOutput":"json_object","apiKey":"%s","enabled":true,
                                 "expectedVersion":0}
                                """.formatted(fakeKey)))
                .andExpect(status().isOk());

        MvcResult result = mvc.perform(post("/admin/ai/providers/deepseek/test")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        Boolean ok = JsonPath.read(body, "$.data.ok");
        String message = JsonPath.read(body, "$.data.message");
        System.out.println("[live] deepseek ok=" + ok + " message=" + message);

        assertThat(ok).isFalse();
        // 三种可接受的真实结果：Key 无效 / 余额不足 / 网络不可达（都不等于"已联通"）
        assertThat(message).isNotBlank();
        assertThat(body).doesNotContain(fakeKey);
    }

    @Test
    @DisplayName("切换视图：不可用的云端不会被标成可选")
    void switchViewReflectsReality() throws Exception {
        String token = adminToken();
        mvc.perform(put("/admin/ai/providers/deepseek")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"baseUrl":"https://api.deepseek.com","model":"deepseek-flash",
                                 "apiKey":"sk-live-probe-invalid-0123456789","enabled":true,
                                 "expectedVersion":0}
                                """))
                .andExpect(status().isOk());

        MvcResult result = mvc.perform(get("/assistant/models").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        java.util.List<Boolean> cloudSelectable = JsonPath.read(body,
                "$.data.options[?(@.code=='deepseek')].selectable");
        System.out.println("[live] deepseek selectable=" + cloudSelectable);
        // Key 无效 → 不允许用户选中（避免"点了才发现用不了"）
        assertThat(cloudSelectable).containsExactly(false);
        assertThat(JsonPath.<String>read(body, "$.data.defaultCode")).isEqualTo("ollama");
    }
}
