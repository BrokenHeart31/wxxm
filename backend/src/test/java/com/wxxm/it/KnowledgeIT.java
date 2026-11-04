package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 知识库端到端（`T-P401`~`T-P405`，MockMvc + 真库）。
 *
 * <p>覆盖的是"能不能用"而不是"类有多少"：
 * 导入 → 分块 → 向量 → 检索 → 来源 → 停用不可见 → 版本取代 → 越权拒绝 → 空结果与失败区分。
 *
 * <p>**embedding 用 `hashing`**（`application-test.yml` 显式配置）：本机无模型，
 * 但索引/检索链路、维度过滤、阈值语义都是同一条代码路径；真实语义模型由
 * `KnowledgeConfig` 的 ollama 分支承担，报告里明确标注该差异。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Tag("it")
@EnabledIfEnvironmentVariable(named = "DB_PASSWORD", matches = ".+", disabledReason = "未设置 DB_PASSWORD，跳过集成测试")
@DisplayName("T-P401~T-P405 知识库")
class KnowledgeIT {

    private static final String PASSWORD = "ItTestPassw0rd!2026";
    private static final long BASE_USER = 9_700_000L;

    private static final String MANUAL = """
            # 屏幕闪烁排查
            ## 现象
            屏幕间歇闪烁，轻压边框时加重。
            ## 原因
            排线接触不良或屏幕总成老化。
            ## 处理
            重新插拔排线；无效则更换屏幕总成。
            """;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;
    private String tokenOf(long seq, String role) throws Exception {
        String username = "it_kb_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + seq;
        jdbc.update("""
                INSERT INTO sys_user (id, username, password_hash, real_name, phone, branch_id, status, deleted_at,
                                      created_by, updated_by)
                VALUES (?, ?, ?, ?, NULL, 1, 1, NULL, 'it', 'it')
                """, BASE_USER + seq, username, encoder.encode(PASSWORD), "IT " + username);
        Long roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE code = ?", Long.class, role);
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES (?, ?, 'it', 'it')",
                BASE_USER + seq, roleId);
        MvcResult result = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.accessToken");
    }

    private MvcResult importMarkdown(String token, String content, String title, String brand,
                                     String model, String version, int docType, Boolean desensitized) throws Exception {
        var request = multipart("/knowledge/documents")
                .file(new MockMultipartFile("file", title + ".md", "text/markdown",
                        content.getBytes(StandardCharsets.UTF_8)))
                .param("title", title)
                .param("docType", String.valueOf(docType))
                .param("source", "IT 样本（自制）")
                .param("docVersion", version)
                .header("Authorization", "Bearer " + token);
        if (brand != null) {
            request.param("brand", brand);
        }
        if (model != null) {
            request.param("deviceModel", model);
        }
        if (desensitized != null) {
            request.param("desensitized", String.valueOf(desensitized));
        }
        return mvc.perform(request).andReturn();
    }

    private MvcResult search(String token, String body) throws Exception {
        return mvc.perform(post("/knowledge/search").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    @Test
    @DisplayName("导入 → 索引 → 检索：命中片段带文档/版本/章节与后端 disclaimer")
    void shouldImportIndexAndSearch() throws Exception {
        String manager = tokenOf(1, "MGR");
        String tech = tokenOf(2, "TECH");

        MvcResult imported = importMarkdown(manager, MANUAL, "IT 屏幕手册", "ACME", "A2337", "v1", 1, null);
        assertThat(imported.getResponse().getStatus()).isEqualTo(200);
        String body = imported.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(body, "$.data.status")).isEqualTo(2);
        assertThat((Integer) JsonPath.read(body, "$.data.chunkCount")).isGreaterThan(0);
        assertThat((String) JsonPath.read(body, "$.data.embeddingModel")).startsWith("hashing-");

        MvcResult result = search(tech, """
                {"query":"屏幕闪烁 排线","brand":"ACME","topK":5}
                """);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String searchBody = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Boolean) JsonPath.read(searchBody, "$.data.matched")).isTrue();
        assertThat((String) JsonPath.read(searchBody, "$.data.disclaimer")).contains("仅供参考");
        assertThat((Boolean) JsonPath.read(searchBody, "$.data.semantic")).isFalse();
        assertThat((String) JsonPath.read(searchBody, "$.data.hits[0].title")).isEqualTo("IT 屏幕手册");
        assertThat((String) JsonPath.read(searchBody, "$.data.hits[0].trustLevel")).isEqualTo("UNTRUSTED_DOCUMENT");
        assertThat((String) JsonPath.read(searchBody, "$.data.hits[0].sectionPath")).contains("屏幕闪烁");
    }

    @Test
    @DisplayName("同内容 + 同版本重复导入：409 + 4601 + 已存在 id")
    void shouldRejectDuplicate() throws Exception {
        String manager = tokenOf(3, "MGR");
        importMarkdown(manager, MANUAL, "IT 重复手册", "ACME", "A2337", "v1", 1, null);

        MvcResult again = importMarkdown(manager, MANUAL, "IT 重复手册", "ACME", "A2337", "v1", 1, null);
        assertThat(again.getResponse().getStatus()).isEqualTo(409);
        assertThat((Integer) JsonPath.read(again.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.code"))
                .isEqualTo(4601);
    }

    @Test
    @DisplayName("停用后检索不可见，重新启用后恢复")
    void shouldHideDisabledDocument() throws Exception {
        String manager = tokenOf(4, "MGR");
        String tech = tokenOf(5, "TECH");
        String imported = importMarkdown(manager, MANUAL, "IT 停用手册", "ACME", "A2337", "v1", 1, null)
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        long id = ((Number) JsonPath.read(imported, "$.data.documentId")).longValue();

        mvc.perform(patch("/knowledge/documents/" + id).header("Authorization", "Bearer " + manager)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(4));

        String afterDisable = search(tech, "{\"query\":\"屏幕闪烁 排线\"}")
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Boolean) JsonPath.read(afterDisable, "$.data.matched")).isFalse();

        mvc.perform(patch("/knowledge/documents/" + id).header("Authorization", "Bearer " + manager)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(2));
        String afterEnable = search(tech, "{\"query\":\"屏幕闪烁 排线\"}")
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Boolean) JsonPath.read(afterEnable, "$.data.matched")).isTrue();
    }

    @Test
    @DisplayName("品牌过滤：只返回同品牌与通用文档，不串品牌")
    void shouldFilterByBrand() throws Exception {
        String manager = tokenOf(6, "MGR");
        String tech = tokenOf(7, "TECH");
        importMarkdown(manager, MANUAL.replace("屏幕闪烁", "屏幕闪烁 ACME"), "IT ACME 手册", "ACME", "A1", "v1", 1, null);
        importMarkdown(manager, MANUAL.replace("屏幕闪烁", "屏幕闪烁 OTHER"), "IT OTHER 手册", "OTHER", "B1", "v1", 1, null);

        String acme = search(tech, "{\"query\":\"屏幕闪烁\",\"brand\":\"ACME\"}")
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        String titles = JsonPath.read(acme, "$.data.hits[*].title").toString();
        assertThat(titles).contains("IT ACME 手册").doesNotContain("IT OTHER 手册");
    }

    @Test
    @DisplayName("无关问题：200 + matched=false（不是错误，也不是硬凑结果）")
    void shouldReturnEmptyForIrrelevantQuery() throws Exception {
        String manager = tokenOf(8, "MGR");
        String tech = tokenOf(9, "TECH");
        importMarkdown(manager, MANUAL, "IT 无关手册", "ACME", "A2337", "v1", 1, null);

        MvcResult result = search(tech, "{\"query\":\"量子纠缠与超导材料\"}");
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Boolean) JsonPath.read(body, "$.data.matched")).isFalse();
        assertThat((java.util.List<?>) JsonPath.read(body, "$.data.hits")).isEmpty();
    }

    @Test
    @DisplayName("案例文档未声明脱敏：400（不允许把未脱敏案例写进知识库）")
    void shouldRejectUndesensitizedCase() throws Exception {
        String manager = tokenOf(10, "MGR");
        MvcResult result = importMarkdown(manager, MANUAL, "IT 案例", "ACME", "A2337", "v1", 2, false);
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("空文档：接收但状态=索引失败，原因可见（不生成假片段）")
    void shouldMarkBlankDocumentFailed() throws Exception {
        String manager = tokenOf(11, "MGR");
        MvcResult result = importMarkdown(manager, "   \n\n  ", "IT 空文档", null, null, "v1", 1, null);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((Integer) JsonPath.read(body, "$.data.status")).isEqualTo(3);
        assertThat((String) JsonPath.read(body, "$.data.parseError")).isNotBlank();
        assertThat((Integer) JsonPath.read(body, "$.data.chunkCount")).isZero();
    }

    @Test
    @DisplayName("新版本上线：旧版本自动停用，检索只返回新版本")
    void shouldSupersedeOldVersion() throws Exception {
        String manager = tokenOf(12, "MGR");
        String tech = tokenOf(13, "TECH");
        importMarkdown(manager, MANUAL, "IT 版本手册", "ACME", "A2337", "v1", 1, null);
        importMarkdown(manager, MANUAL.replace("重新插拔排线", "更换屏幕总成"), "IT 版本手册", "ACME", "A2337", "v2", 1, null);

        String hits = search(tech, "{\"query\":\"屏幕闪烁\"}").getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        String versions = JsonPath.read(hits, "$.data.hits[*].docVersion").toString();
        assertThat(versions).contains("v2").doesNotContain("v1");
    }

    @Test
    @DisplayName("越权：无 kb:read 的角色（FIN）检索与列表均 403")
    void shouldForbidRoleWithoutReadPermission() throws Exception {
        String fin = tokenOf(14, "FIN");
        assertThat(search(fin, "{\"query\":\"屏幕闪烁\"}").getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get("/knowledge/documents").header("Authorization", "Bearer " + fin))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("无 kb:manage 的角色（TECH）不能导入：403")
    void shouldForbidImportWithoutManagePermission() throws Exception {
        String tech = tokenOf(15, "TECH");
        MvcResult result = importMarkdown(tech, MANUAL, "IT 越权导入", null, null, "v1", 1, null);
        assertThat(result.getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("型号规范化：'小米13' 与 '小米 13' 命中同一篇手册，并标注为本机型资料（P1-03）")
    void shouldMatchModelRegardlessOfSpacing() throws Exception {
        String manager = tokenOf(17, "MGR");
        String tech = tokenOf(18, "TECH");
        String manual = """
                # 屏幕总成更换 SOP
                ## 加热与预热
                拆屏前用加热台把边框加热到 80 度，预热 3 分钟再下刀。
                ## 复装
                复装后做气密与触控自检。
                """;
        importMarkdown(manager, manual, "IT 型号手册", "小米", "小米 13", "v1", 3, null);

        for (String spelling : List.of("小米13", "小米 13", "小米　　13")) {
            String body = search(tech, """
                    {"query":"加热台 预热 边框","brand":"小米","deviceModel":"%s","topK":5}
                    """.formatted(spelling)).getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat((Boolean) JsonPath.read(body, "$.data.matched"))
                    .as("deviceModel=%s 应命中", spelling).isTrue();
            assertThat((String) JsonPath.read(body, "$.data.scopeMatch")).isEqualTo("MODEL");
            assertThat((String) JsonPath.read(body, "$.data.hits[0].title")).isEqualTo("IT 型号手册");
            assertThat((String) JsonPath.read(body, "$.data.hits[0].scopeMatch")).isEqualTo("MODEL");
        }

        // 不同型号不能被并进来：Pro 版没有手册时只应命中通用资料（或空）
        String pro = search(tech, """
                {"query":"加热台 预热 边框","brand":"小米","deviceModel":"小米 13 Pro","topK":5}
                """).getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((String) JsonPath.read(pro, "$.data.scopeMatch")).isNotEqualTo("MODEL");
        String proHits = JsonPath.read(pro, "$.data.hits[*].title").toString();
        assertThat(proHits).doesNotContain("IT 型号手册");
    }

    @Test
    @DisplayName("重建索引：片段重建、状态保持已索引")
    void shouldReindex() throws Exception {
        String manager = tokenOf(16, "MGR");
        String imported = importMarkdown(manager, MANUAL, "IT 重建索引", "ACME", "A2337", "v1", 1, null)
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        long id = ((Number) JsonPath.read(imported, "$.data.documentId")).longValue();
        int before = (Integer) JsonPath.read(imported, "$.data.chunkCount");

        MvcResult result = mvc.perform(post("/knowledge/documents/" + id + "/reindex")
                        .header("Authorization", "Bearer " + manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(2))
                .andReturn();
        int after = JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.chunkCount");
        assertThat(after).isEqualTo(before);
    }
}
