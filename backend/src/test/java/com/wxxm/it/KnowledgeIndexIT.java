package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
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

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 索引一致性、批量重建与模型切换（`T-P403` 二轮 / `ADR-0071`）。
 *
 * <p><b>为什么这个类不用 `@Transactional`</b>：重建是**异步**的，后台线程用自己的连接，
 * 看不到测试事务里未提交的数据。若包在事务里，`totalDocs` 永远是 0，测出来的"成功"是假的。
 * 因此这里真实提交、跑完自己清理（`@AfterEach` 按标题前缀删）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Tag("it")
@EnabledIfEnvironmentVariable(named = "DB_PASSWORD", matches = ".+", disabledReason = "未设置 DB_PASSWORD，跳过集成测试")
@DisplayName("T-P403 二轮 索引一致性")
class KnowledgeIndexIT {

    private static final String PASSWORD = "ItTestPassw0rd!2026";
    private static final String TITLE = "IT 索引一致性手册";
    private static final long USER_ID = 9_770_001L;

    private static final String MANUAL = """
            # IT 索引一致性手册
            ## 屏幕闪烁
            屏幕间歇闪烁时先断电重压排线，仍异常则更换屏幕总成。
            ## 电池更换
            电池鼓包必须隔离，禁止继续充电。
            """;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;

    private String token() throws Exception {
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE id = ?", Integer.class, USER_ID);
        if (existing == null || existing == 0) {
            jdbc.update("""
                    INSERT INTO sys_user (id, username, password_hash, real_name, phone, branch_id, status, deleted_at,
                                          created_by, updated_by)
                    VALUES (?, 'it_kb_index_mgr', ?, 'IT index', NULL, 1, 1, NULL, 'it', 'it')
                    """, USER_ID, encoder.encode(PASSWORD));
            Long roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE code = 'MGR'", Long.class);
            jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES (?, ?, 'it', 'it')",
                    USER_ID, roleId);
        }
        MvcResult result = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"it_kb_index_mgr\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.accessToken");
    }

    private long importDoc(String token) throws Exception {
        MvcResult result = mvc.perform(multipart("/knowledge/documents")
                        .file(new MockMultipartFile("file", "it-index.md", "text/markdown",
                                MANUAL.getBytes(StandardCharsets.UTF_8)))
                        .param("title", TITLE)
                        .param("docType", "1")
                        .param("source", "IT 样本（自制）")
                        .param("docVersion", "v1")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.documentId")).longValue();
    }

    @AfterEach
    void cleanup() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM kb_document WHERE title = ?", Long.class, TITLE);
        for (Long id : ids) {
            jdbc.update("DELETE FROM kb_chunk WHERE document_id = ?", id);
        }
        jdbc.update("DELETE FROM kb_document WHERE title = ?", TITLE);
        jdbc.update("DELETE FROM kb_index_run WHERE created_by LIKE 'it_kb%'");
        // 本类**不 Rollback**，夹具账号要自己清掉（否则会在开发库里留一个 it_kb_index_mgr）
        jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", USER_ID);
        jdbc.update("DELETE FROM sys_user WHERE id = ?", USER_ID);
    }

    @Test
    @DisplayName("索引状态：模型/维度/覆盖度可查，且与导入结果一致")
    void shouldReportIndexStatus() throws Exception {
        String token = token();
        long id = importDoc(token);

        MvcResult result = mvc.perform(get("/knowledge/index-status").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((String) JsonPath.read(body, "$.data.modelId")).startsWith("hashing-");
        assertThat((Integer) JsonPath.read(body, "$.data.dimension")).isEqualTo(384);
        assertThat((Integer) JsonPath.read(body, "$.data.indexedDocs")).isGreaterThanOrEqualTo(1);
        assertThat((Integer) JsonPath.read(body, "$.data.staleDocs")).isZero();
        assertThat((Integer) JsonPath.read(body, "$.data.searchableChunks")).isGreaterThan(0);

        String model = jdbc.queryForObject("SELECT embedding_model FROM kb_document WHERE id = ?", String.class, id);
        assertThat((String) JsonPath.read(body, "$.data.modelId")).isEqualTo(model);
    }

    @Test
    @DisplayName("模型不一致的片段不参与检索（连字面通道也不行）")
    void shouldExcludeChunksOfOtherModel() throws Exception {
        String token = token();
        long id = importDoc(token);
        // 真实场景是"换了模型配置但还没重建"：文档与片段都停在旧模型上
        jdbc.update("UPDATE kb_chunk SET embedding_model = 'other-model-v9' WHERE document_id = ?", id);
        jdbc.update("UPDATE kb_document SET embedding_model = 'other-model-v9' WHERE id = ?", id);

        MvcResult result = mvc.perform(post("/knowledge/search").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"屏幕闪烁 排线\",\"topK\":5}"))
                .andExpect(status().isOk()).andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((Boolean) JsonPath.read(body, "$.data.matched")).isFalse();
        assertThat((List<?>) JsonPath.read(body, "$.data.hits")).isEmpty();
        assertThat((Integer) JsonPath.read(body, "$.data.index.staleDocs")).isGreaterThanOrEqualTo(1);
        assertThat((String) JsonPath.read(body, "$.data.index.warning")).contains("旧模型");
    }

    @Test
    @DisplayName("批量重建 STALE：把旧模型文档拉回当前模型，任务记录成功且可重复执行")
    void shouldRebuildStaleDocuments() throws Exception {
        String token = token();
        long id = importDoc(token);
        String currentModel = jdbc.queryForObject(
                "SELECT embedding_model FROM kb_document WHERE id = ?", String.class, id);
        jdbc.update("UPDATE kb_document SET embedding_model = 'stale-model-v1' WHERE id = ?", id);

        MvcResult started = mvc.perform(post("/knowledge/reindex").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"scope\":\"STALE\"}"))
                .andExpect(status().isOk()).andReturn();
        long runId = ((Number) JsonPath.read(started.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.runId")).longValue();

        String status = "";
        String body = "";
        long deadline = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < deadline) {
            MvcResult poll = mvc.perform(get("/knowledge/reindex/" + runId)
                    .header("Authorization", "Bearer " + token)).andReturn();
            body = poll.getResponse().getContentAsString(StandardCharsets.UTF_8);
            status = JsonPath.read(body, "$.data.statusLabel");
            if (!"进行中".equals(status)) {
                break;
            }
            Thread.sleep(200);
        }

        assertThat(status).as("重建未在 60s 内结束：%s", body).isEqualTo("全部成功");
        assertThat((Integer) JsonPath.read(body, "$.data.succeededDocs")).isGreaterThanOrEqualTo(1);
        assertThat((Integer) JsonPath.read(body, "$.data.failedDocs")).isZero();
        assertThat(jdbc.queryForObject("SELECT embedding_model FROM kb_document WHERE id = ?", String.class, id))
                .isEqualTo(currentModel);
        assertThat(jdbc.queryForObject("SELECT status FROM kb_document WHERE id = ?", Integer.class, id))
                .isEqualTo(2);

        // 再跑一次：没有 stale 文档，应当立即成功且 totalDocs=0（幂等、不重复插块）
        MvcResult again = mvc.perform(post("/knowledge/reindex").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"scope\":\"STALE\"}"))
                .andExpect(status().isOk()).andReturn();
        assertThat((Integer) JsonPath.read(again.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.totalDocs")).isZero();
    }

    @Test
    @DisplayName("把旧模型索引的文档重新启用：409（不允许'启用但检索不到'）")
    void shouldRejectEnablingStaleDocument() throws Exception {
        String token = token();
        long id = importDoc(token);
        jdbc.update("UPDATE kb_document SET embedding_model = 'stale-model-v1' WHERE id = ?", id);

        MvcResult result = mvc.perform(patch("/knowledge/documents/" + id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat((Integer) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.code"))
                .isEqualTo(4604);
    }
}
