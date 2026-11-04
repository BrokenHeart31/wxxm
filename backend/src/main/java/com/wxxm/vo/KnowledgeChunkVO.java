package com.wxxm.vo;

import com.wxxm.entity.KbChunk;

/**
 * 知识片段视图（文档详情/预览用）。
 *
 * @param chunkId       块 id
 * @param chunkNo       文档内顺序
 * @param blockType     1 正文 / 2 表格 / 3 章节父块
 * @param heading       标题
 * @param sectionPath   章节路径
 * @param content       正文（父块只有标题与路径）
 * @param pageNo        页码（可空）
 * @param tokenEstimate 估算 token
 * @param charStart     原文起点
 * @param charEnd       原文终点
 * @param embedded      是否已有向量
 */
public record KnowledgeChunkVO(Long chunkId, Integer chunkNo, Integer blockType, String heading,
                               String sectionPath, String content, Integer pageNo, Integer tokenEstimate,
                               Integer charStart, Integer charEnd, Boolean embedded) {

    public static KnowledgeChunkVO of(KbChunk chunk) {
        return new KnowledgeChunkVO(chunk.id, chunk.chunkNo, chunk.blockType, chunk.heading,
                chunk.sectionPath, chunk.content, chunk.pageNo, chunk.tokenEstimate,
                chunk.charStart, chunk.charEnd, chunk.embedding != null);
    }
}
