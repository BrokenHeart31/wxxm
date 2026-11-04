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
 * 索引状态（`T-P403` 二轮）。
 *
 * <p>把"当前用哪个模型、有多少文档还没进这个索引"算成一次可对外查询的事实。
 * 检索响应与状态页都用它，**只有一份口径**——否则界面说"25 篇"、检索说"20 篇"，
 * 没人能判断到底少的是哪 5 篇。
 */
@Service
public class KnowledgeIndexStatusService {

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final KbIndexRunMapper runMapper;
    private final EmbeddingProvider embeddingProvider;

    public KnowledgeIndexStatusService(KbDocumentMapper documentMapper, KbChunkMapper chunkMapper,
                                       KbIndexRunMapper runMapper, EmbeddingProvider embeddingProvider) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.runMapper = runMapper;
        this.embeddingProvider = embeddingProvider;
    }

    /** 当前状态（含最近一次重建任务）。 */
    public KnowledgeIndexStatusVO status() {
        KbIndexStats stats = documentMapper.indexStats(embeddingProvider.modelId(),
                embeddingProvider.dimension());
        long chunks = chunkMapper.countSearchableByModel(embeddingProvider.modelId(),
                embeddingProvider.dimension());
        return KnowledgeIndexStatusVO.of(stats, chunks, embeddingProvider.modelId(),
                embeddingProvider.revision(), embeddingProvider.dimension(), embeddingProvider.semantic(),
                KnowledgeIndexRunVO.of(runMapper.findLatest()));
    }

    /** 精简版（检索响应用；不查历史任务，少一次往返）。 */
    public KnowledgeIndexStatusVO.Brief brief() {
        return status().brief();
    }
}
