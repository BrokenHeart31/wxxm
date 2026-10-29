package com.wxxm.vo;

/**
 * 诊断版本列表项（`endpoints-order.md §7 ⑩`）。
 *
 * @param revisionId     版本 id
 * @param revisionNo     版本号（从 1 递增）
 * @param result         结论字符串码（`REPAIRABLE` / `NFF` / `UNREPAIRABLE`）
 * @param faultType      故障类型
 * @param suggestedAction 建议处置
 * @param materialChange 是否实质变更（0/1）
 * @param changeSummary  修订说明
 * @param evidenceCount  该版证据张数（`attachment WHERE biz_type=1 AND biz_id=revision.id`）
 * @param isCurrent      是否为当前生效版
 * @param createdBy      创建人
 * @param createdAt      创建时间
 */
public record DiagnosisItem(long revisionId,
                            int revisionNo,
                            String result,
                            String faultType,
                            String suggestedAction,
                            int materialChange,
                            String changeSummary,
                            long evidenceCount,
                            boolean isCurrent,
                            String createdBy,
                            String createdAt) {
}
