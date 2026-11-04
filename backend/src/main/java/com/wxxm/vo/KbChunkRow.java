package com.wxxm.vo;

/**
 * 检索候选行（`kb_chunk` ⋈ `kb_document` 的扁平投影）。
 *
 * <p>只放检索真正用到的列：向量 + 范数 + 文本 + 来源元数据。
 * **不查** `content` 之外的正文副本、不查作者与创建时间（检索不需要）。
 */
public class KbChunkRow {

    public Long chunkId;
    public Long documentId;
    public Long parentId;
    public Integer chunkNo;
    public Integer blockType;
    public String heading;
    public String sectionPath;
    public String content;
    public Integer pageNo;
    public String embeddingModel;
    public Integer embeddingDim;
    public byte[] embedding;
    public Double embeddingNorm;

    /** 文档侧。 */
    public String docTitle;
    public Integer docType;
    public String docVersion;
    public String brand;
    public String deviceModel;
    /** 规范化键（检索过滤与"是否命中具体型号"判定用；null = 通用文档）。 */
    public String brandNorm;
    public String deviceModelNorm;
    public String source;
}
