package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `attachment` 映射（DDL `V7__after_sales.sql` §3.23）。
 *
 * <p>三条必须同时成立的约束（`ADR-0046`）：
 * <ol>
 *   <li>`biz_id NOT NULL`，因此"暂存"用 `biz_id=0` 表达（`api-spec §1.1`，`V9-4` 技术债）；</li>
 *   <li>一行**任一时刻只有一个归属**：`biz_id` 单列单值保证这一点，语义（谁能改绑）只在服务层；</li>
 *   <li>`storage_key` **不出网**：对外只用 `id`，键值只在服务端用于定位文件。</li>
 * </ol>
 */
public class Attachment {

    public Long id;
    /** 1 诊断证据 / 2 质检 / 3 交付签名 / 4 售后 / 5 客户证件（`ck_att_type`）。 */
    public Integer bizType;
    /** 关联业务对象 id；`0` = 暂存（仅 `biz_type=1` 允许）。 */
    public Long bizId;
    /** 原始文件名（已消毒，不含路径分隔符与控制字符）。 */
    public String fileName;
    /** MIME：**以服务端嗅探结果为准**，不采信客户端声明。 */
    public String contentType;
    public Long sizeBytes;
    /** 内容 SHA-256 小写 hex。 */
    public String sha256;
    /** 存储键（`att/{yyyyMMdd}/{sha256}{ext}`），不存 URL。 */
    public String storageKey;
    /** 上传人：员工为 username，客户为 `CUSTOMER:{id}`（`AuditActor`）。 */
    public String uploadedBy;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
