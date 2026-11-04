package com.wxxm.service.knowledge;

import com.wxxm.mapper.KbChunkMapper;
import com.wxxm.mapper.KbDocumentMapper;
import com.wxxm.mapper.KbIndexRunMapper;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.vo.KbIndexStats;
import com.wxxm.vo.KnowledgeIndexRunVO;
import com.wxxm.vo.KnowledgeIndexStatusVO;
import org.springframework.stereotype.Service;

/**
 * 索引状态（`T-P403` 二轮 / `P4` 四轮加缓存）。
 *
 * <p>把"当前用哪个模型、有多少文档还没进这个索引"算成一次可对外查询的事实。
 * 检索响应与状态页都用它，**只有一份口径**——否则界面说"25 篇"、检索说"20 篇"，
 * 没人能判断到底少的是哪 5 篇。
 *
 * <p><b>为什么要有缓存</b>：检索响应里带索引摘要（用于提示"有 N 篇因换模型暂时搜不到"），
 * 而算这个摘要要跑一次 `COUNT(*)` over `kb_chunk ⋈ kb_document`。审测实测：
 * 5 万块时这一条 SQL 在默认 buffer pool 下要 0.9~6.3 s——**它和检索本身无关，
 * 却让每次检索都付一次全表统计的钱**。现在按 {@link #BRIEF_TTL_MS} 缓存，
 * 并在导入/重建/启停后显式失效。
 */
@Service
public class KnowledgeIndexStatusService {

    /** 检索侧摘要的缓存时长（毫秒）。管理端走 {@link #status()}，不吃缓存。 */
    private static final long BRIEF_TTL_MS = 5000L;

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final KbIndexRunMapper runMapper;
    private final EmbeddingProvider embeddingProvider;
    private final com.wxxm.config.KnowledgeProperties properties;

    private volatile KnowledgeIndexStatusVO cachedBrief;
    private volatile long cachedAt;

    public KnowledgeIndexStatusService(KbDocumentMapper documentMapper, KbChunkMapper chunkMapper,
                                       KbIndexRunMapper runMapper, EmbeddingProvider embeddingProvider,
                                       com.wxxm.config.KnowledgeProperties properties) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.runMapper = runMapper;
        this.embeddingProvider = embeddingProvider;
        this.properties = properties;
    }

    /** 当前状态（**实时**，含最近一次重建任务；管理端用）。 */
    public KnowledgeIndexStatusVO status() {
        return compute();
    }

    /**
     * 精简版（检索响应用）：命中缓存则不查库。
     *
     * <p>缓存只影响"提示文案里的篇数"，不影响检索结果本身；5 s 的滞后可以接受，
     * 换来的是每次检索少一次全表 COUNT。
     *
     * @return 索引摘要
     */
    public KnowledgeIndexStatusVO.Brief brief() {
        long now = System.currentTimeMillis();
        KnowledgeIndexStatusVO snapshot = cachedBrief;
        if (snapshot == null || now - cachedAt > BRIEF_TTL_MS) {
            snapshot = compute();
            cachedBrief = snapshot;
            cachedAt = now;
        }
        return snapshot.brief();
    }

    /** 显式失效（导入 / 重建 / 启停后调用，让管理端立刻看到新状态）。 */
    public void invalidate() {
        cachedBrief = null;
    }

    private KnowledgeIndexStatusVO compute() {
        KbIndexStats stats = documentMapper.indexStats(embeddingProvider.modelId(),
                embeddingProvider.dimension());
        long chunks = chunkMapper.countSearchableByModel(embeddingProvider.modelId(),
                embeddingProvider.dimension());
        com.wxxm.config.KnowledgeProperties.Retrieval cfg = properties.getRetrieval();
        KnowledgeIndexStatusVO.RetrievalConfig retrieval = new KnowledgeIndexStatusVO.RetrievalConfig(
                cfg.getMinSimilarity(), cfg.getMinCoverage(), cfg.getRrfK(), cfg.getTopK(),
                cfg.getBatchSize(), cfg.getMaxScanChunks());
        return KnowledgeIndexStatusVO.of(stats, chunks, embeddingProvider.modelId(),
                embeddingProvider.revision(), embeddingProvider.dimension(), embeddingProvider.semantic(),
                retrieval, KnowledgeIndexRunVO.of(runMapper.findLatest()));
    }
}
