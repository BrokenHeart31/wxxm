package com.wxxm.service.knowledge;

import com.wxxm.mapper.KbChunkMapper;
import com.wxxm.mapper.KbDocumentMapper;
import com.wxxm.entity.KbChunk;
import com.wxxm.service.knowledge.chunk.ChunkSplitter;
import com.wxxm.service.knowledge.embed.EmbeddingVector;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * 索引写入（`T-P402` / `T-P403`）：**一个事务内**删旧块、写父块与子块、更新文档状态。
 *
 * <p>为什么单独一个 Bean：`@Transactional` 靠代理生效，放在 `KnowledgeDocumentService` 里自调用
 * 会绕过代理（注解形同虚设）。解析与 embedding 在事务外（慢、且失败不需要回滚），
 * 只有"写块 + 改状态"需要原子性。
 */
@Service
public class KnowledgeIndexStore {

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;

    public KnowledgeIndexStore(KbDocumentMapper documentMapper, KbChunkMapper chunkMapper) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
    }

    /**
     * 用新结果替换整篇文档的索引。
     *
     * @param documentId 文档 id
     * @param specs      分块（含父块）
     * @param vectors    子块向量（顺序与 specs 中 `blockType!=3` 一致）
     * @param model      embedding 模型标识
     * @param dimension  维度
     * @param actor      操作人
     * @param brandNorm  品牌规范化键（`V12`；与块写入同事务，保证"能检索"与"能被过滤到"一致）
     * @param modelNorm  型号规范化键（同上）
     * @return 写入的可检索子块数
     */
    @Transactional
    public int replaceIndex(Long documentId, List<ChunkSplitter.ChunkSpec> specs, List<float[]> vectors,
                            String model, int dimension, String actor,
                            String brandNorm, String modelNorm) {
        chunkMapper.deleteByDocument(documentId);
        Long currentParent = null;
        int vectorIndex = 0;
        int searchable = 0;
        List<KbChunk> buffer = new ArrayList<>(100);
        for (ChunkSplitter.ChunkSpec spec : specs) {
            KbChunk chunk = toEntity(documentId, spec);
            if (spec.blockType() == 3) {
                flush(buffer);
                chunkMapper.insertOne(chunk);
                currentParent = chunk.id;
                continue;
            }
            if (vectorIndex >= vectors.size()) {
                throw new IllegalStateException("向量数量少于子块数量（内部缺陷）");
            }
            float[] vector = vectors.get(vectorIndex++);
            chunk.parentId = currentParent;
            chunk.embeddingModel = model;
            chunk.embeddingDim = dimension;
            chunk.embedding = EmbeddingVector.encode(vector);
            chunk.embeddingNorm = EmbeddingVector.norm(vector);
            buffer.add(chunk);
            searchable++;
            if (buffer.size() >= 100) {
                flush(buffer);
            }
        }
        flush(buffer);
        documentMapper.markIndexed(documentId, searchable, model, dimension, LocalDateTime.now(), actor);
        documentMapper.updateScopeNorm(documentId, brandNorm, modelNorm);
        return searchable;
    }

    private void flush(List<KbChunk> buffer) {
        if (!buffer.isEmpty()) {
            chunkMapper.insertBatch(buffer);
            buffer.clear();
        }
    }

    private static KbChunk toEntity(Long documentId, ChunkSplitter.ChunkSpec spec) {
        KbChunk chunk = new KbChunk();
        chunk.documentId = documentId;
        chunk.chunkNo = spec.chunkNo();
        chunk.blockType = spec.blockType();
        chunk.heading = truncate(spec.heading(), 255);
        chunk.sectionPath = truncate(spec.sectionPath(), 500);
        chunk.content = spec.content();
        chunk.contentHash = sha256(spec.content());
        chunk.charStart = spec.charStart();
        chunk.charEnd = spec.charEnd();
        chunk.pageNo = spec.pageNo();
        chunk.tokenEstimate = spec.tokenEstimate();
        return chunk;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }
}
