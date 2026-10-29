package com.wxxm.vo;

import java.util.List;

/**
 * `GET /api/orders/{id}` 的聚合详情（`endpoints-order.md §3 ⑩`）。
 *
 * <p>字段用 `public`（Jackson 默认序列化公有字段）：本 VO 有 30+ 字段，用 record 会让构造调用不可读。
 *
 * <p>**客户视图裁剪**（`§3 ⑩` 尾段）：`CUSTOMER` 主体不返回 `inspectionFee`、`paidAmount`、
 * `receivableAmount`、`blockedReason`、审批信息、技师手机号、`warrantyBasis` 内部说明。
 * 裁剪在 `OrderService#detail` 里按主体类型做，**不接受客户端指定**（无 `includeInternal` 入参）。
 */
public class OrderDetailVO {

    public long orderId;
    public String orderNo;
    public int statusCode;
    public String statusLabel;
    public int version;
    public int quoteStatusCode;
    public int nff;
    public String blockedReason;
    public String faultDesc;

    /** 检测费（客户视图置 null）。 */
    public String inspectionFee;
    /** 实收（客户视图置 null）。 */
    public String paidAmount;
    public String receiverName;
    public String receiverPhoneMasked;
    public String deliveredAt;

    public int warrantyStatus;
    public String warrantyStatusLabel;
    public String warrantyRuleCode;
    /** 内部依据说明（客户视图置 null）。 */
    public String warrantyBasis;
    public Integer warrantyMonths;
    public String warrantyEndAt;

    /** 应收（派生值，不落库；`warranty_status IN (1,3)` → 0）。 */
    public String receivableAmount;

    public CustomerView customer;
    public DeviceView device;
    public DiagnosisView currentDiagnosis;
    public QuoteSummaryView currentQuoteSummary;
    public List<QcRoundView> qcRounds;
    public List<ReportRefView> reports;
    public List<String> allowedActions;
    /** 阻塞原因说明（客户视图置 null）。 */
    public String blockedSince;

    /** 客户片段（手机号已脱敏）。 */
    public static class CustomerView {
        public long customerId;
        public String name;
        public String phoneMasked;
        public Integer type;
    }

    /** 设备片段（保修规则三输入全给）。 */
    public static class DeviceView {
        public long deviceId;
        public String brand;
        public String model;
        public String sn;
        public String purchaseDate;
        public String purchaseChannel;
        public Integer warrantyMonths;
    }

    /** 当前诊断片段。 */
    public static class DiagnosisView {
        public long revisionId;
        public int revisionNo;
        public String faultType;
        public String result;
        public String suggestedAction;
        public int materialChange;
        public String changeSummary;
        public Integer qcRequired;
        public String createdAt;
    }

    /** 当前报价摘要。 */
    public static class QuoteSummaryView {
        public long versionId;
        public int versionNo;
        public String status;
        public String amountNet;
        public String taxAmount;
        public String amountGross;
        public String snapshotHash;
        public String sentAt;
        public String confirmedAt;
    }

    /** 质检轮次片段（本段无质检端点，结构先留齐以免详情随 T-P205 变形）。 */
    public static class QcRoundView {
        /**
         * 质检轮次 id（`qc_check.id`）——`PASS_QC` / `QC_RETURN` 的 `payload.qcCheckId` 来源（`ADR-0059`）。
         *
         * <p>此前只有 `roundNo`，前端无法拼出动作载荷，只能靠"刚提交时的返回值"——刷新即丢，
         * 导致"质检通过"在 UI 上不可达（`R37` 的真实根因）。
         */
        public long qcCheckId;
        public int roundNo;
        public int result;
        public String inspector;
        public String checkedAt;
    }

    /** 报告片段（本段无报告端点，结构先留齐）。 */
    public static class ReportRefView {
        public long reportVersionId;
        public String reportNo;
        public int versionNo;
        public int status;
        public String contentHash;
    }
}
