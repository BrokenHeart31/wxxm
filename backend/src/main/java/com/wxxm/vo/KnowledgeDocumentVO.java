package com.wxxm.vo;

import com.wxxm.entity.KbDocument;

/**
 * 知识文档视图（管理端）。
 *
 * <p>**不含 `storage_key`**：与附件同一条纪律——键是服务端定位信息，不出网。
 * `fileHash` 可以出网：它用于去重提示与"同文件不同版本"的辨识，不构成路径信息。
 */
public record KnowledgeDocumentVO(Long documentId, String title, Integer docType, String docTypeLabel,
                                  String brand, String deviceModel, String docVersion, String source,
                                  String fileName, String mimeType, Long sizeBytes, String fileHash,
                                  Integer status, String statusLabel, String parseError, Integer chunkCount,
                                  String embeddingModel, Integer embeddingDim, String parsedAt,
                                  String indexedAt, Boolean enabled, String createdBy, String createdAt,
                                  String updatedAt, Boolean needsReindex) {

    public static KnowledgeDocumentVO of(KbDocument d) {
        return of(d, null, null);
    }

    /**
     * 带"是否需要重建"判定的视图（`T-P403` 二轮）。
     *
     * <p>`needsReindex=true` 表示这篇文档的索引不属于当前 embedding 模型（或维度不同），
     * 在检索里**看不到**它。管理页必须能一眼看出这件事，否则换模型后会出现
     * "文档还在列表里、检索却搜不到"的困惑。
     *
     * @param d            实体
     * @param currentModel 当前模型标识（null = 不做判定，字段返回 null）
     * @param currentDim   当前维度
     */
    public static KnowledgeDocumentVO of(KbDocument d, String currentModel, Integer currentDim) {
        Boolean needsReindex = currentModel == null ? null
                : !(currentModel.equals(d.embeddingModel)
                    && d.embeddingDim != null && d.embeddingDim.equals(currentDim));
        return new KnowledgeDocumentVO(d.id, d.title, d.docType, typeLabel(d.docType),
                d.brand, d.deviceModel, d.docVersion, d.source, d.fileName, d.mimeType, d.sizeBytes, d.fileHash,
                d.status, statusLabel(d.status), d.parseError,
                d.chunkCount == null ? 0 : d.chunkCount, d.embeddingModel, d.embeddingDim,
                d.parsedAt == null ? null : d.parsedAt.toString(),
                d.indexedAt == null ? null : d.indexedAt.toString(),
                d.enabled != null && d.enabled == 1, d.createdBy,
                d.createdAt == null ? null : d.createdAt.toString(),
                d.updatedAt == null ? null : d.updatedAt.toString(), needsReindex);
    }

    /** 文档类型标签（1~6）。 */
    public static String typeLabel(Integer type) {
        if (type == null) {
            return "未知";
        }
        return switch (type) {
            case 1 -> "维修手册";
            case 2 -> "维修案例";
            case 3 -> "操作 SOP";
            case 4 -> "故障代码";
            case 5 -> "质检规范";
            case 6 -> "售后政策";
            default -> "未知";
        };
    }

    /** 状态标签（与 `kb_document.status` 一致）。 */
    public static String statusLabel(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case 0 -> "待索引";
            case 1 -> "索引中";
            case 2 -> "已索引";
            case 3 -> "索引失败";
            case 4 -> "已停用";
            default -> "未知";
        };
    }
}
