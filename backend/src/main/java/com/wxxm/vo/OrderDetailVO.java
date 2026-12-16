package com.wxxm.vo;

import com.wxxm.domain.device.DeviceKind;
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
    /**
     * 当前阶段的操作能力计划（`ROUND-2` / 七）：状态 + 权限 + 前置条件 + 主/次操作。
     *
     * <p>与 {@link #allowedActions} 并存的原因：后者是**状态机口径**的纯枚举列表（历史契约，
     * 有单测钉死），前者是**面向页面渲染**的投影（含权限与阻断原因）。两者不得互相替代：
     * 删掉 `allowedActions` 会破坏既有契约，只留它则前端只能继续自己猜权限与前置。
     *
     * <p>客户视图与财务视图为 {@code null}（它们没有业务动作权限）。
     */
    public OrderCapabilityVO capability;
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
        public DeviceKind deviceKind;
        /** 仅用于设备结构展示，不改变档案中的已确认类型。 */
        public DeviceKind structureKind;
        public String sn;
        public String purchaseDate;
        public String purchaseChannel;
        public Integer warrantyMonths;
    }

    /** 当前诊断片段。 */
    public static class DiagnosisView {
        public String symptom;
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

    /**
     * 本单可见附件（只读补口，`ADR-0061`）。
     *
     * <p>**不含 `storageKey`**：下载只走 `GET /api/attachments/{id}`，由服务端反查归属并鉴权。
     * `bizId` 出网是为了让前端能区分"本单证据池 / 诊断版本证据 / 交付签名"三类归属，
     * 从而在交付时只列出 `bizType=3` 的签名件。
     */
    public static class AttachmentView {
        public long attachmentId;
        /** 1 诊断 / 2 质检 / 3 交付签名 / 4 售后 / 5 客户证件。 */
        public int bizType;
        /** 归属对象 id：`order.id` / `diagnosis_revision.id` / `0`（暂存）。 */
        public long bizId;
        public String fileName;
        public String contentType;
        public long sizeBytes;
        public String uploadedBy;
        /** 上传人**当前**显示名（读取时关联；非操作时快照，见 ADR-0065） */
        public String uploadedByName;
        public Boolean uploadedByActive;
        public String createdAt;
    }

    /**
     * NFF 结案的通过审批（只读补口，`ADR-0061`）。
     *
     * <p>`NFF_CLOSE` 的 `payload.approvalId` 必须来自**已存在的通过审批**。此前没有任何读取入口，
     * 前端只能伪造或永久不开放该动作（`R37` 的最后一块）。这里只暴露"已通过的 `biz_type=1` 记录"，
     * 没有记录时为 `null` —— **不返回 `decision=2`（驳回）**，否则前端会把驳回当成可结案凭据。
     */
    public static class ApprovalView {
        public long approvalId;
        public String approver;
        /** 审批人**当前**显示名（读取时关联；非操作时快照，见 ADR-0065） */
        public String approverName;
        public Boolean approverActive;
        public String approvedAt;
        public String comment;
    }

    /** 附件列表（按上传顺序；`CUSTOMER` 视图不返回）。 */
    public List<AttachmentView> attachments;

    /**
     * 本单已标记的故障部件（`ROUND-2` / 2.1；`V20`）。
     *
     * <p>与 3D 结构面板的 `partId` 同源，因此"设备结构"分区可以直接把已标记的部件高亮出来，
     * 诊断与交付也读同一份清单。客户视图与财务视图为空数组。
     */
    public List<FaultPartVO> faultParts;

    /** NFF 通过审批；无则 `null`（`CUSTOMER` 视图不返回）。 */
    public ApprovalView nffApproval;

    /** 由最新诊断的提交人及当前员工权限计算。 */
    public boolean canReviewNoFault;
}
