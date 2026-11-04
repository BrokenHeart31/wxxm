package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `kb_chunk` 映射（`V10__knowledge_base.sql`）。
 *
 * <p>父子块：`blockType=3` 是章节父块（只有标题与摘要，不参与检索、不写向量）；
 * `blockType=1/2` 是可检索子块，`parentId` 指向父块。
 *
 * <p>向量以 `float32` 小端数组存 `embedding`（MySQL 8.0.44 无 `VECTOR` 类型，`ADR-0070`），
 * `embeddingNorm` 预先算好供余弦使用；换模型必须整篇重建（`embeddingModel` 参与匹配）。
 */
public class KbChunk {

    public Long id;
    public Long documentId;
    public Long parentId;
    public Integer chunkNo;
    /** 1 正文 / 2 表格 / 3 章节父块。 */
    public Integer blockType;
    public String heading;
    public String sectionPath;
    public String content;
    public String contentHash;
    public Integer charStart;
    public Integer charEnd;
    public Integer pageNo;
    public Integer tokenEstimate;
    public String embeddingModel;
    public Integer embeddingDim;
    public byte[] embedding;
    public Double embeddingNorm;
    public LocalDateTime createdAt;
}
