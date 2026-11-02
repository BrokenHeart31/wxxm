package com.wxxm.vo;

/**
 * 附件元数据出网视图（`endpoints-qc-report.md §9 ⑩` + 工单详情只读补口 `ADR-0061`）。
 *
 * <p>**不含 `storageKey`**：存储键是服务端定位文件的内部标识，出网即等于泄露可枚举路径的线索。
 * 下载一律 `GET /api/attachments/{attachmentId}`，鉴权按归属反查，不靠"知道路径"。
 *
 * @param attachmentId 附件 id
 * @param bizType      1 诊断 / 2 质检 / 3 交付签名 / 4 售后 / 5 客户证件
 * @param bizId        归属对象 id（`0` = 暂存）
 * @param fileName     原始文件名（已消毒）
 * @param contentType  服务端嗅探出的 MIME
 * @param sizeBytes    字节数
 * @param sha256       内容哈希
 * @param uploadedBy   上传人稳定主体（`ptype:id`，落库原值）
 * @param uploadedByName 上传人**当前**显示名（读取时关联；查不到为 null，见 ADR-0065）
 * @param uploadedByActive 该员工当前是否启用（null=非员工或查不到）
 * @param createdAt    上传时间（ISO-8601）
 * @param deduped      是否命中同人同内容暂存件（仅上传响应有意义）
 */
public record AttachmentVO(Long attachmentId,
                           Integer bizType,
                           Long bizId,
                           String fileName,
                           String contentType,
                           Long sizeBytes,
                           String sha256,
                           String uploadedBy,
                           String uploadedByName,
                           Boolean uploadedByActive,
                           String createdAt,
                           boolean deduped) {
}
