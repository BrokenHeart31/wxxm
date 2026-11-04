package com.wxxm.unit;

import com.wxxm.common.exception.KnowledgeIndexUnavailableException;
import com.wxxm.config.KnowledgeProperties;
import com.wxxm.mapper.KbChunkMapper;
import com.wxxm.service.knowledge.embed.EmbeddingException;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.embed.EmbeddingVector;
import com.wxxm.service.knowledge.retrieval.KnowledgeRetriever;
import com.wxxm.vo.KbChunkRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 检索门控（`T-P403` 二轮）。
 *
 * <p>这组用例锁住三件事：
 * <ol>
 *   <li><b>模型一致性</b>：模型标识与维度必须作为**检索条件**传给 SQL，而不是查回来再过滤；</li>
 *   <li><b>门控是"语义下限 或 字面覆盖率"</b>：归一化词法分数不能当门限（它恒有 1.0）；</li>
 *   <li><b>"没搜到"与"检索失败"不同</b>：前者返回空结果，后者抛 503 语义的异常。</li>
 * </ol>
 */
class KnowledgeRetrieverTest {

    private static final int DIM = 4;

    private final KbChunkMapper mapper = mock(KbChunkMapper.class);
    private final KnowledgeProperties properties = new KnowledgeProperties();

    /** 固定查询向量 [1,0,0,0]。 */
    private static final class StubProvider implements EmbeddingProvider {
        boolean fail;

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

    @Test
    @DisplayName("语义通道：余弦达到下限即命中（即使字面完全不同）")
    void shouldHitBySemanticOnly() {
        // 向量完全一致 → 余弦 1.0；内容与查询无任何共同词
        when(mapper.findSearchCandidates(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of(row(1, "电池更换步骤说明", new float[]{1f, 0f, 0f, 0f})));
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);

        KnowledgeRetriever.Outcome outcome = retriever.search("屏幕竖线", null, null, null, 5);

        assertThat(outcome.hits()).hasSize(1);
        assertThat(outcome.hits().get(0).similarity).isEqualTo(1.0);
    }

    @Test
    @DisplayName("字面通道：余弦为 0 但查询词覆盖充分时仍命中（如型号、错误码）")
    void shouldHitByCoverageOnly() {
        // 正交向量 → 余弦 0；内容覆盖了查询的两个实词
        when(mapper.findSearchCandidates(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of(row(1, "屏幕出现竖线时需要检查排线", new float[]{0f, 1f, 0f, 0f})));
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);

        KnowledgeRetriever.Outcome outcome = retriever.search("屏幕竖线", null, null, null, 5);

        assertThat(outcome.hits()).hasSize(1);
        assertThat(outcome.hits().get(0).similarity).isZero();
        // 覆盖率约 0.29：查询 3 个二元组里命中 2 个，未命中的"幕竖"因 df=0 拿到最高 IDF，
        // 所以覆盖率被压低——这正是"绝对量"该有的行为（罕见词没出现就是没出现）。
        assertThat(outcome.hits().get(0).coverage)
                .isGreaterThanOrEqualTo(properties.getRetrieval().getMinCoverage());
    }

    @Test
    @DisplayName("低相关：余弦 0.5（低于 0.55）且几乎无字面覆盖 → 不命中")
    void shouldRejectLowRelevance() {
        double y = Math.sqrt(1 - 0.25);
        when(mapper.findSearchCandidates(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of(row(1, "电池更换步骤说明", new float[]{0.5f, (float) y, 0f, 0f})));
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);

        KnowledgeRetriever.Outcome outcome = retriever.search("屏幕竖线", null, null, null, 5);

        assertThat(outcome.hits()).isEmpty();
        assertThat(outcome.candidates()).isEqualTo(1);
    }

    @Test
    @DisplayName("模型标识与维度作为检索条件下发（不允许查回来再过滤）")
    void shouldPassModelAndDimensionAsQueryCondition() {
        when(mapper.findSearchCandidates(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of());
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, new StubProvider(), properties);

        retriever.search("屏幕", "苹果", "iPhone 13", List.of(1, 2), 5);

        verify(mapper).findSearchCandidates(eq("苹果"), eq("iPhone 13"), eq(List.of(1, 2)),
                eq("test:model"), eq(DIM), eq(properties.getRetrieval().getCandidateLimit()));
    }

    @Test
    @DisplayName("没有候选：直接返回空结果，不调用模型（省一次 300ms 的推理）")
    void shouldNotEmbedWhenNoCandidates() {
        when(mapper.findSearchCandidates(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of());
        StubProvider provider = new StubProvider();
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, provider, properties);

        KnowledgeRetriever.Outcome outcome = retriever.search("任意问题", null, null, null, 5);

        assertThat(outcome.hits()).isEmpty();
        assertThat(outcome.candidates()).isZero();
        // 无候选时不应该再花一次模型调用（这里用"失败也不影响结果"间接证明没有调用）
        provider.fail = true;
        assertThat(retriever.search("任意问题", null, null, null, 5).hits()).isEmpty();
    }

    @Test
    @DisplayName("模型不可用：抛明确异常（503 语义），而不是返回空结果冒充'没搜到'")
    void shouldDistinguishUnavailableFromNoMatch() {
        when(mapper.findSearchCandidates(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of(row(1, "屏幕竖线", new float[]{1f, 0f, 0f, 0f})));
        StubProvider provider = new StubProvider();
        provider.fail = true;
        KnowledgeRetriever retriever = new KnowledgeRetriever(mapper, provider, properties);

        assertThatThrownBy(() -> retriever.search("屏幕竖线", null, null, null, 5))
                .isInstanceOf(KnowledgeIndexUnavailableException.class);
    }
}
