package com.wxxm.it;

import com.wxxm.common.exception.KnowledgeConflictException;
import com.wxxm.entity.KbDocument;
import com.wxxm.entity.KbIndexRun;
import com.wxxm.mapper.KbDocumentMapper;
import com.wxxm.mapper.KbIndexRunMapper;
import com.wxxm.service.knowledge.KnowledgeRebuildService;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 重建生命周期（`P4` 四轮，审测 `P1-04/05/06`）。
 *
 * <p>只测**数据库层面可判定的性质**，不真的去向量化几百篇文档（那会把测试变成压测）：
 * <ul>
 *   <li>游标分页能把 520 篇全部走完，不重不漏、不因 id 靠后饿死；</li>
 *   <li>同一时刻只允许一条 `status=0`（唯一键 = 原子认领）；</li>
 *   <li>心跳超期才判中断；心跳新鲜的任务不会被误杀；</li>
 *   <li>`status=1` 超期会被回收成 `status=3` 并写明原因，不再永久不可检索。</li>
 * </ul>
 *
 * <p><b>不用 {@code @Transactional}</b>：与 `KnowledgeIndexIT` 同理——异步任务用自己的连接，
 * 事务里的数据它看不见。这里真实提交，`@AfterEach` 按标题前缀清理。
 */
@SpringBootTest
@ActiveProfiles("test")
@Tag("it")
@EnabledIfEnvironmentVariable(named = "DB_PASSWORD", matches = ".+", disabledReason = "未设置 DB_PASSWORD，跳过集成测试")
@DisplayName("P4 四轮 重建生命周期")
class KnowledgeRebuildLifecycleIT {

    private static final String PREFIX = "IT-生命周期-";
    private static final int MANY = 520;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private KbDocumentMapper documentMapper;
    @Autowired
    private KbIndexRunMapper runMapper;
    @Autowired
    private KnowledgeRebuildService rebuildService;
    @Autowired
    private EmbeddingProvider embeddingProvider;

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE c FROM kb_chunk c JOIN kb_document d ON d.id = c.document_id WHERE d.title LIKE ?",
                PREFIX + "%");
        jdbc.update("DELETE FROM kb_document WHERE title LIKE ?", PREFIX + "%");
        jdbc.update("DELETE FROM kb_index_run WHERE created_by = 'it-lifecycle'");
    }

    /** 直接插文档行（不建块、不落文件）：只为验证游标分页。 */
    private long insertDocument(int seq, int status, LocalDateTime updatedAt) {
        jdbc.update("""
                INSERT INTO kb_document (title, doc_type, brand, device_model, brand_norm, device_model_norm,
                                         doc_version, source, file_name, mime_type, size_bytes, file_hash,
                                         storage_key, status, chunk_count, embedding_model, embedding_dim,
                                         parsed_at, indexed_at, enabled, created_by, updated_by, updated_at)
                VALUES (?, 1, NULL, NULL, NULL, NULL, 'v1', 'IT', ?, 'text/markdown', 100, ?, ?, ?, 1, ?, ?, NULL,
                        NULL, 1, 'it-lifecycle', 'it-lifecycle', ?)
                """, PREFIX + seq, "lifecycle-" + seq + ".md", String.format("lc-%056d", seq),
                "kb/it/" + seq, status, embeddingProvider.modelId(), embeddingProvider.dimension(), updatedAt);
        return jdbc.queryForObject("SELECT id FROM kb_document WHERE file_hash = ?", Long.class,
                String.format("lc-%056d", seq));
    }

    @Test
    @DisplayName("游标分页：520 篇全部被访问，不重复、不跳号（旧的 LIMIT 500 到不了第 501 篇）")
    void shouldPageThroughMoreThanFiveHundredDocuments() {
        for (int i = 1; i <= MANY; i++) {
            insertDocument(i, 2, LocalDateTime.now());
        }
        String modelId = embeddingProvider.modelId();
        int dimension = embeddingProvider.dimension();
        // 共享库里可能还有别的文档；断言"至少包含本用例的 520 篇"，而不是"整表恰好 520"
        assertThat(documentMapper.countRebuildCandidates("ALL", null, null, modelId, dimension))
                .isGreaterThanOrEqualTo(MANY);

        List<Long> visited = new ArrayList<>();
        Long afterId = null;
        while (true) {
            List<KbDocument> page = documentMapper.findRebuildBatch("ALL", null, null, modelId, dimension,
                    afterId, 50);
            if (page.isEmpty()) {
                break;
            }
            page.forEach(document -> visited.add(document.id));
            afterId = page.get(page.size() - 1).id;
            assertThat(page.size()).isLessThanOrEqualTo(50);
        }

        // 不假设"整表只有本用例的 520 篇"：只要求"自己的 520 篇全部被访问、不重复、不跳号"
        assertThat(visited.size()).isGreaterThanOrEqualTo(MANY);
        assertThat(new HashSet<>(visited)).hasSize(visited.size());
        assertThat(visited).isSorted();
        List<Long> ownIds = jdbc.queryForList("SELECT id FROM kb_document WHERE title LIKE ?",
                Long.class, PREFIX + "%");
        assertThat(ownIds).hasSize(MANY);
        assertThat(visited).containsAll(ownIds);
        // 明确证明"第 501 篇之后"也在里面：取最后插入的那篇
        Long lastId = jdbc.queryForObject("SELECT MAX(id) FROM kb_document WHERE title LIKE ?", Long.class,
                PREFIX + "%");
        assertThat(visited).contains(lastId);
    }

    @Test
    @DisplayName("原子认领：已有一条 status=0 时，第二次插入被唯一键拒绝")
    void shouldRejectSecondRunningTask() {
        KbIndexRun running = new KbIndexRun();
        running.modelId = embeddingProvider.modelId();
        running.dimension = embeddingProvider.dimension();
        running.scope = "STALE";
        running.forceRebuild = 0;
        running.totalDocs = 0;
        running.heartbeatAt = LocalDateTime.now();
        running.leaseOwner = "it-lifecycle";
        running.createdBy = "it-lifecycle";
        runMapper.insert(running);

        assertThatThrownBy(() -> {
            KbIndexRun second = new KbIndexRun();
            second.modelId = embeddingProvider.modelId();
            second.dimension = embeddingProvider.dimension();
            second.scope = "STALE";
            second.forceRebuild = 0;
            second.totalDocs = 0;
            second.heartbeatAt = LocalDateTime.now();
            second.leaseOwner = "it-lifecycle";
            second.createdBy = "it-lifecycle";
            runMapper.insert(second);
        }).isInstanceOf(DuplicateKeyException.class);

        // 服务层把它翻译成 409 语义
        assertThatThrownBy(() -> rebuildService.start("STALE", null, null, "it-lifecycle"))
                .isInstanceOf(KnowledgeConflictException.class);
        jdbc.update("UPDATE kb_index_run SET status = 3, finished_at = NOW(3) WHERE created_by = 'it-lifecycle'");
    }

    @Test
    @DisplayName("租约：心跳过期的任务被判中断，心跳新鲜的任务不会被误杀")
    void shouldExpireOnlyStaleRuns() {
        KbIndexRun stale = new KbIndexRun();
        stale.modelId = embeddingProvider.modelId();
        stale.dimension = embeddingProvider.dimension();
        stale.scope = "STALE";
        stale.forceRebuild = 0;
        stale.totalDocs = 0;
        stale.heartbeatAt = LocalDateTime.now().minusHours(2);
        stale.leaseOwner = "it-lifecycle";
        stale.createdBy = "it-lifecycle";
        runMapper.insert(stale);

        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(15);
        assertThat(runMapper.expireStale(cutoff, "心跳超时")).isEqualTo(1);
        KbIndexRun after = runMapper.findById(stale.id);
        assertThat(after.status).isEqualTo(3);
        assertThat(after.error).contains("心跳超时");

        // 心跳新鲜的任务：同样的 cutoff 不应命中
        KbIndexRun fresh = new KbIndexRun();
        fresh.modelId = embeddingProvider.modelId();
        fresh.dimension = embeddingProvider.dimension();
        fresh.scope = "STALE";
        fresh.forceRebuild = 0;
        fresh.totalDocs = 0;
        fresh.heartbeatAt = LocalDateTime.now();
        fresh.leaseOwner = "it-lifecycle";
        fresh.createdBy = "it-lifecycle";
        runMapper.insert(fresh);
        assertThat(runMapper.expireStale(cutoff, "心跳超时")).isZero();
        assertThat(runMapper.findById(fresh.id).status).isZero();
        jdbc.update("UPDATE kb_index_run SET status = 3, finished_at = NOW(3) WHERE created_by = 'it-lifecycle'");
    }

    @Test
    @DisplayName("崩溃残留：status=1 超期被回收成 status=3 并写明原因，可以再次被 STALE 选中")
    void shouldRecoverStaleIndexingDocuments() {
        long staleId = insertDocument(9001, 1, LocalDateTime.now().minusHours(3));
        long freshId = insertDocument(9002, 1, LocalDateTime.now());

        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(15);
        int recovered = documentMapper.resetStaleIndexing(cutoff, "索引中断（测试）");

        assertThat(recovered).isGreaterThanOrEqualTo(1);
        KbDocument staleDoc = documentMapper.findById(staleId);
        assertThat(staleDoc.status).isEqualTo(3);
        assertThat(staleDoc.parseError).contains("索引中断");
        // 正在索引（updated_at 新鲜）的文档不受影响
        assertThat(documentMapper.findById(freshId).status).isEqualTo(1);

        // 回收后 STALE 能重新选中它
        List<KbDocument> candidates = documentMapper.findRebuildBatch("STALE", null, null,
                embeddingProvider.modelId(), embeddingProvider.dimension(), null, 50);
        Set<Long> ids = new HashSet<>();
        candidates.forEach(document -> ids.add(document.id));
        assertThat(ids).contains(staleId);
    }
}
