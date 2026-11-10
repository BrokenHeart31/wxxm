package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AI Provider 在线配置（`ROUND-2` / 三）。
 *
 * <p><b>本组最重要的一条断言</b>：密钥写进去之后，**任何响应都读不回来**。
 * 这比"能不能连上 DeepSeek"更关键——连不上只是不可用，读得回来则是安全事故。
 */
class AiProviderConfigIT extends AbstractOrderItSupport {

    private static final long ADMIN = 9_881_001L;

    private String adminToken() throws Exception {
        createUser(ADMIN, "it_ai_admin", BRANCH_MAIN, "ADMIN");
        return login("it_ai_admin");
    }

    @Test
    @DisplayName("列表：两个来源，未配置的云端如实显示「未配置」")
    void listProviders() throws Exception {
        String token = adminToken();

        MvcResult result = mvc.perform(get("/admin/ai/providers").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        // 逐项读，不用 JSONPath 过滤器：2 条数据的过滤器断言可读性差且易误判
        for (int i = 0; i < 2; i++) {
            String code = JsonPath.read(body, "$.data[" + i + "].code");
            Boolean enabled = JsonPath.read(body, "$.data[" + i + "].enabled");
            String status = JsonPath.read(body, "$.data[" + i + "].status");
            if ("deepseek".equals(code)) {
                assertThat(enabled).isFalse();
                assertThat(status).isIn("DISABLED", "UNCONFIGURED");
            }
        }
    }

    @Test
    @DisplayName("保存密钥：响应只给掩码，库里只有密文")
    void saveKeyNeverEchoes() throws Exception {
        String token = adminToken();
        String plain = "sk-it-test-0123456789abcdef";

        MvcResult saved = mvc.perform(put("/admin/ai/providers/deepseek")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"baseUrl":"https://api.deepseek.com","model":"deepseek-flash",
                                 "models":["deepseek-flash","deepseek-v4-pro"],
                                 "structuredOutput":"json_object","apiKey":"%s","enabled":true,
                                 "expectedVersion":0}
                                """.formatted(plain)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.configured").value(true))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andReturn();

        String body = saved.getResponse().getContentAsString(StandardCharsets.UTF_8);
        // 响应里不存在明文 Key；只有掩码
        assertThat(body).doesNotContain(plain);
        String hint = JsonPath.read(body, "$.data.keyHint");
        assertThat(hint).startsWith("sk-i").endsWith("cdef");

        // 库里是密文（v1: 前缀），没有明文
        String stored = jdbc.queryForObject(
                "SELECT cipher_text FROM sys_secret WHERE secret_name = ?", String.class, "ai.deepseek.api-key");
        assertThat(stored).startsWith("v1:").doesNotContain(plain);
    }

    @Test
    @DisplayName("留空保存不冲掉已有密钥；清除哨兵才删除")
    void blankKeyKeepsExistingAndClearRemoves() throws Exception {
        String token = adminToken();
        String plain = "sk-it-keep-0123456789abcdef";
        mvc.perform(put("/admin/ai/providers/deepseek")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"baseUrl":"https://api.deepseek.com","model":"deepseek-flash",
                                 "apiKey":"%s","enabled":true,"expectedVersion":0}
                                """.formatted(plain)))
                .andExpect(status().isOk());
        Integer version = jdbc.queryForObject(
                "SELECT row_version FROM ai_provider WHERE provider_code = 'deepseek'", Integer.class);

        // 只改模型、不传 Key
        mvc.perform(put("/admin/ai/providers/deepseek")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"baseUrl":"https://api.deepseek.com","model":"deepseek-v4-pro",
                                 "enabled":true,"expectedVersion":%d}
                                """.formatted(version)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.model").value("deepseek-v4-pro"))
                .andExpect(jsonPath("$.data.configured").value(true));

        Integer stillThere = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_secret WHERE secret_name = 'ai.deepseek.api-key'", Integer.class);
        assertThat(stillThere).isEqualTo(1);

        Integer version2 = jdbc.queryForObject(
                "SELECT row_version FROM ai_provider WHERE provider_code = 'deepseek'", Integer.class);
        mvc.perform(put("/admin/ai/providers/deepseek")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"baseUrl":"https://api.deepseek.com","model":"deepseek-v4-pro",
                                 "apiKey":"__CLEAR__","enabled":false,"expectedVersion":%d}
                                """.formatted(version2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.configured").value(false));

        Integer gone = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_secret WHERE secret_name = 'ai.deepseek.api-key'", Integer.class);
        assertThat(gone).isZero();
    }

    @Test
    @DisplayName("版本冲突返回 409（并发保存不会静默覆盖）")
    void staleVersionConflicts() throws Exception {
        String token = adminToken();
        mvc.perform(put("/admin/ai/providers/ollama")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"baseUrl":"http://127.0.0.1:11434","model":"qwen3:4b-instruct",
                                 "enabled":true,"expectedVersion":99}
                                """))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("未配置云端时连接测试返回明确结论，而不是抛 500")
    void testUnconfiguredCloud() throws Exception {
        String token = adminToken();

        mvc.perform(post("/admin/ai/providers/deepseek/test")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(false))
                .andExpect(jsonPath("$.data.status").value("DISABLED"));
    }

    @Test
    @DisplayName("助手模型切换视图：不含服务地址与密钥")
    void assistantModelSwitchView() throws Exception {
        createUser(9_881_002L, "it_ai_tech", BRANCH_MAIN, "TECH");
        String techToken = login("it_ai_tech");

        MvcResult result = mvc.perform(get("/assistant/models").header("Authorization", "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.options.length()").value(2))
                .andReturn();

        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain("baseUrl").doesNotContain("api.deepseek").doesNotContain("keyHint");
    }
}
