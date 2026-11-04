package com.wxxm.unit;

import com.wxxm.common.exception.KnowledgeIndexUnavailableException;
import com.wxxm.config.KnowledgeProperties;
import com.wxxm.mapper.KbChunkMapper;
import com.wxxm.service.knowledge.embed.EmbeddingException;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.embed.EmbeddingVector;
import com.wxxm.service.knowledge.retrieval.DeviceModelNormalizer;
import com.wxxm.service.knowledge.retrieval.KnowledgeRetriever;
import com.wxxm.service.knowledge.retrieval.KnowledgeTokenizer;
import com.wxxm.vo.KbChunkRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 检索器（`T-P403` 二轮 / `P4` 四轮重写候选生成）。
 *
 * <p>这组用例锁住四件事：
 * <ol>
 *   <li><b>候选覆盖</b>：所有批次都会被扫到，不存在"前 N 条之后再也看不见"；
 *       高 id 的文档与低 id 的文档机会相同（审测 `P1-01` 的回归）；</li>
 *   <li><b>模型一致性</b>：模型标识与维度必须作为**检索条件**传给 SQL；</li>
 *   <li><b>门控</b>：余弦下限 或 IDF 覆盖率下限，两者之一即可命中；</li>
 *   <li><b>"没搜到"与"检索失败"不同</b>：前者空结果，后者抛 503 语义异常。</li>
 * </ol>
 */
class KnowledgeRetrieverTest {

    private static final int DIM = 4;

    private final KbChunkMapper mapper = mock(KbChunkMapper.class);
    private final KnowledgeProperties properties = new KnowledgeProperties();

    /** 固定查询向量 [1,0,0,0]。 */
    private static final class StubProvider implements EmbeddingProvider {
        boolean fail;
        int calls;

        @Override
        public String modelId() {
            return "test:model";
        }

        @Override
        public int dimension() {
            return DIM;
        }

        @Override
        public boolean semantic() {
            return true;
        }

        @Override
        public float[] embed(String text) {
            calls++;
            if (fail) {
                throw new EmbeddingException.Unavailable("模型服务连不上");
            }
            return new float[]{1f, 0f, 0f, 0f};
        }
    }

    private static KbChunkRow row(long id, String content, float[] vector) {
        KbChunkRow row = new KbChunkRow();
        row.chunkId = id;
        row.documentId = 1L;
        row.chunkNo = (int) id;
        row.blockType = 1;
        row.content = content;
        row.heading = "H";
        row.sectionPath = "T > H";
        row.docTitle = "T";
        row.docType = 1;
        row.docVersion = "v1";
        row.pageNo = 1;
        row.embeddingModel = "test:model";
        row.embeddingDim = DIM;
        row.embedding = EmbeddingVector.encode(vector);
        row.embeddingNorm = EmbeddingVector.norm(vector);
        return row;
    }

    /** 单批返回全部给定行（小于 batchSize 即结束），`findRowsByIds` 按 id 回表。 */
    private void stubRows(List<KbChunkRow> rows) {
        when(mapper.findCandidateBatch(any(), any(), any(), any(), anyInt(), anyLong(), anyInt()))
                .thenReturn(rows);
        when(mapper.findRowsByIds(any())).thenAnswer(invocation -> {
            List<Long> ids = invocation.getArgument(0);
            List<KbChunkRow> matched = new ArrayList<>();
            for (KbChunkRow candidate : rows) {
                if (ids.contains(candidate.chunkId)) {
                    matched.add(candidate);
                }
            }
            return matched;
        });
    }

    /** 按 id 游标模拟分页。 */
    private void stubPaged(List<KbChunkRow> rows) {
        when(mapper.findCandidateBatch(any(), any(), any(), any(), anyInt(), anyLong(), anyInt()))
                .thenAnswer(invocation -> {
                    long afterId = invocation.getArgument(5);
                    int batchSize = invocation.getArgument(6);
                    List<KbChunkRow> page = new ArrayList<>();
                    for (KbChunkRow candidate : rows) {
                        if (candidate.chunkId > afterId && page.size() < batchSize) {
                            page.add(candidate);
                        }
                    }
                    return page;
                });
        when(mapper.findRowsByIds(any())).thenAnswer(invocation -> {
            List<Long> ids = invocation.getArgument(0);
            return rows.stream().filter(candidate -> ids.contains(candidate.chunkId)).toList();
        });
    }

    @Test
    @DisplayName("语义通道：余弦达到下限即命中（即使字面完全不同）")
    void shouldHitBySemanticOnly() {
        stubRows(List.of(row(1, "电池更换步骤说明", new float[]{1f, 0f, 0f, 0f})));
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);

        KnowledgeRetriever.Outcome outcome = retriever.search("屏幕竖线", null, null, null, 5);

        assertThat(outcome.hits()).hasSize(1);
        assertThat(outcome.hits().get(0).similarity).isEqualTo(1.0);
        assertThat(outcome.scanned()).isEqualTo(1);
        assertThat(outcome.truncated()).isFalse();
    }

    @Test
    @DisplayName("字面通道：余弦为 0 但查询词覆盖充分时仍命中（如型号、错误码）")
    void shouldHitByCoverageOnly() {
        stubRows(List.of(row(1, "屏幕出现竖线时需要检查排线", new float[]{0f, 1f, 0f, 0f})));
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);

        KnowledgeRetriever.Outcome outcome = retriever.search("屏幕竖线", null, null, null, 5);

        assertThat(outcome.hits()).hasSize(1);
        assertThat(outcome.hits().get(0).similarity).isZero();
        // 覆盖率是绝对量：查询 3 个二元组里命中 2 个，未命中的"幕竖"因 df=0 拿到最高 IDF，
        // 所以覆盖率被压低——这正是"罕见词没出现就是没出现"。
        assertThat(outcome.hits().get(0).coverage)
                .isGreaterThanOrEqualTo(properties.getRetrieval().getMinCoverage());
    }

    @Test
    @DisplayName("低相关：余弦 0.5（低于 0.55）且几乎无字面覆盖 → 不命中")
    void shouldRejectLowRelevance() {
        double y = Math.sqrt(1 - 0.25);
        stubRows(List.of(row(1, "电池更换步骤说明", new float[]{0.5f, (float) y, 0f, 0f})));
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);

        KnowledgeRetriever.Outcome outcome = retriever.search("屏幕竖线", null, null, null, 5);

        assertThat(outcome.hits()).isEmpty();
        assertThat(outcome.scanned()).isEqualTo(1);
    }

    @Test
    @DisplayName("候选覆盖：分页扫描读完全部批次，高 id 文档不会因位置靠后被丢弃（P1-01 回归）")
    void shouldScanEveryBatchRegardlessOfId() {
        List<KbChunkRow> rows = new ArrayList<>();
        for (long id = 1; id <= 400; id++) {
            rows.add(row(id, "电池更换步骤说明", new float[]{0f, 1f, 0f, 0f}));
        }
        rows.add(row(999_999L, "屏幕竖线需要更换排线", new float[]{1f, 0f, 0f, 0f}));
        properties.getRetrieval().setBatchSize(50);
        stubPaged(rows);

        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);
        KnowledgeRetriever.Outcome outcome = retriever.search("屏幕竖线", null, null, null, 5);

        assertThat(outcome.scanned()).isEqualTo(401);
        assertThat(outcome.hits()).hasSize(1);
        assertThat(outcome.hits().get(0).row.chunkId).isEqualTo(999_999L);
    }

    @Test
    @DisplayName("安全阀：超过 maxScanChunks 时 truncated=true，不静默少给结果")
    void shouldReportTruncationInsteadOfSilentlyDropping() {
        List<KbChunkRow> rows = new ArrayList<>();
        for (long id = 1; id <= 120; id++) {
            rows.add(row(id, "屏幕竖线", new float[]{1f, 0f, 0f, 0f}));
        }
        properties.getRetrieval().setBatchSize(50);
        properties.getRetrieval().setMaxScanChunks(50);
        stubPaged(rows);

        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);
        KnowledgeRetriever.Outcome outcome = retriever.search("屏幕竖线", null, null, null, 5);

        assertThat(outcome.truncated()).isTrue();
        assertThat(outcome.scanned()).isEqualTo(50);
    }

    @Test
    @DisplayName("部分候选未命中时，Top-K 排序不能拿绝对下标去索引局部得分数组（越界回归）")
    void shouldSelectTopKWhenSomeCandidatesAreFilteredOut() {
        List<KbChunkRow> rows = List.of(
                row(1, "电池更换步骤说明", new float[]{0f, 1f, 0f, 0f}),   // 不命中
                row(2, "屏幕竖线需要更换排线", new float[]{1f, 0f, 0f, 0f}), // 命中
                row(3, "屏幕闪烁先查排线", new float[]{1f, 0f, 0f, 0f}));   // 命中
        stubRows(rows);
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);

        KnowledgeRetriever.Outcome outcome = retriever.search("屏幕竖线", null, null, null, 5);

        assertThat(outcome.scanned()).isEqualTo(3);
        assertThat(outcome.hits()).hasSize(2);
        assertThat(outcome.hits()).extracting(hit -> hit.row.chunkId).containsExactlyInAnyOrder(2L, 3L);
    }

    @Test
    @DisplayName("品牌/型号以规范化键下发（'小米 13' 与 '小米13' 等价）")
    void shouldPassNormalizedScopeAsQueryCondition() {
        when(mapper.findCandidateBatch(any(), any(), any(), any(), anyInt(), anyLong(), anyInt()))
                .thenReturn(List.of());
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);

        retriever.search("屏幕", "苹果 ", " iPhone－13 ", List.of(1, 2), 5);

        verify(mapper).findCandidateBatch(eq("苹果"), eq("iphone13"), eq(List.of(1, 2)),
                eq("test:model"), eq(DIM), eq(0L), eq(properties.getRetrieval().getBatchSize()));
    }

    @Test
    @DisplayName("没有候选：直接返回空结果，不调用模型（省一次 300ms 的推理）")
    void shouldNotEmbedWhenNoCandidates() {
        when(mapper.findCandidateBatch(any(), any(), any(), any(), anyInt(), anyLong(), anyInt()))
                .thenReturn(List.of());
        StubProvider provider = new StubProvider();
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, provider, properties);

        KnowledgeRetriever.Outcome outcome = retriever.search("任意问题", null, null, null, 5);

        assertThat(outcome.hits()).isEmpty();
        assertThat(outcome.scanned()).isZero();
        assertThat(provider.calls).isZero();
    }

    @Test
    @DisplayName("模型不可用：抛明确异常（503 语义），而不是返回空结果冒充'没搜到'")
    void shouldDistinguishUnavailableFromNoMatch() {
        stubRows(List.of(row(1, "屏幕竖线", new float[]{1f, 0f, 0f, 0f})));
        StubProvider provider = new StubProvider();
        provider.fail = true;
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, provider, properties);

        assertThatThrownBy(() -> retriever.search("屏幕竖线", null, null, null, 5))
                .isInstanceOf(KnowledgeIndexUnavailableException.class);
    }

    @Test
    @DisplayName("词元键：keyCount 与 forEachKey 次数一致（热路径不能少算词元）")
    void shouldCountTokensConsistently() {
        AtomicLong count = new AtomicLong();
        int reported = KnowledgeTokenizer.forEachKey("屏幕闪烁 E3", key -> count.incrementAndGet());
        assertThat(reported).isEqualTo((int) count.get());
        assertThat(reported).isEqualTo(KnowledgeTokenizer.keyCount("屏幕闪烁 E3"));
        assertThat(DeviceModelNormalizer.normalize("   ")).isNull();
    }
}
