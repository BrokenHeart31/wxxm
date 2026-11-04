package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `kb_document` 映射（`V10__knowledge_base.sql`）。
 *
 * <p>一行 = 一份文档的一个版本。同一 `file_hash + doc_version` 只允许一条活跃记录
 * （`uk_kb_doc_hash_version`，逻辑删除由 `active_flag` 生成列参与）。
 *
 * <p>状态语义（`status`）：
 * <pre>
 *   0 待索引 → 1 索引中 → 2 已索引
 *                 └────→ 3 失败（parse_error 说明原因，可重试 reindex）
 *   任意 → 4 停用（enabled=0；检索不可见，chunk 保留供审计）
 * </pre>
 */
public class KbDocument {

    public Long id;
    /** 1 手册 / 2 案例 / 3 SOP / 4 故障码 / 5 质检规范 / 6 政策。 */
    public Integer docType;
    public String title;
    /** 品牌；NULL 表示通用（不限定品牌）。 */
    public String brand;
    /** 适用型号；NULL 表示通用。 */
    public String deviceModel;
    public String docVersion;
    /** 来源说明（版权/出处），入库时必填，避免"无来源的知识"。 */
    public String source;
    public String fileName;
    public String mimeType;
    public Long sizeBytes;
    public String fileHash;
    public String storageKey;
    /** 0 待索引 / 1 索引中 / 2 已索引 / 3 失败 / 4 停用。 */
    public Integer status;
    public String parseError;
    public Integer chunkCount;
    public String embeddingModel;
    public Integer embeddingDim;
    public LocalDateTime parsedAt;
    public LocalDateTime indexedAt;
    public Integer enabled;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
    public LocalDateTime deletedAt;
}
