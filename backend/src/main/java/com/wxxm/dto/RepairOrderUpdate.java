package com.wxxm.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * `repair_order` 的**条件更新参数载体**（仅供 `RepairOrderMapper.applyUpdate` 使用）。
 *
 * <p>设计意图：把"23 个可能的列变更"收敛成**一条**带 `<if>` 的动态 UPDATE，从而保证
 * `version = version + 1`、`WHERE id=? AND version=?` 只有一处实现（`C-08`：0 行 = 状态已变，
 * 必须映射到 `4106`，不得散落成 8 个各写一遍的方法）。
 *
 * <p>全部字段为 `public`：MyBatis 通过 `Reflector` 直读公有字段，`<if test="x != null">` 也按字段解析。
 * 语义约定：**null = 不改该列**；布尔开关用于"显式置 NULL"这类无法用 null 表达的场景。
 */
public class RepairOrderUpdate {

    /** 目标工单 id（必填）。 */
    public Long id;
    /** 期望版本（必填，乐观锁）。 */
    public Integer expectedVersion;
    /**
     * 期望当前状态（可选）：动作类更新必须给出，作为"条件 UPDATE"的第二重保护
     * （`WHERE id=? AND version=? AND status=?`）；`PATCH` / 保修裁决等不改状态的路径传 null。
     */
    public Integer fromStatus;
    /** 操作者 username（服务端判定）。 */
    public String actor;

    /** 新状态；null = 不改（`PATCH` / 保修裁决）。 */
    public Integer status;
    /** 故障描述（`PATCH`）。 */
    public String faultDesc;
    /** 生效诊断版本指针（提交诊断）。 */
    public Long currentDiagnosisRevisionId;

    /** 报价状态码（`0..5`）。 */
    public Integer quoteStatus;
    /** `true` = 把 `current_quote_version_id` 显式置 NULL（无法用 null 表达）。 */
    public boolean clearQuotePointer;
    /** 指向某报价版本（与 {@link #clearQuotePointer} 互斥）。 */
    public Long setQuotePointer;
    /**
     * 指向某报告版本（`POST /reports` 生成草稿、`DELIVER` 生成交付草稿时回写
     * `repair_order.current_report_version_id`）。
     */
    public Long setReportPointer;

    /** NFF 标记（`NFF_CLOSE` 置 1）。 */
    public Integer nff;
    /** 维修说明（`COMPLETE_REPAIR`）。 */
    public String repairNote;
    /** 检测费（服务端常量 `INSPECTION_FEE`，`REFUSE_REPAIR`）。 */
    public BigDecimal inspectionFee;
    /** 取消原因闭集码 1~5。 */
    public Integer cancelReasonCode;

    /**
     * `true` = 本单交付：**一条 UPDATE 同写** `delivered_at`/`receiver_*`/`paid_amount`/
     * `warranty_months`/`warranty_end_at`（`ck_ro_delivered` + `ck_ro_warranty_end`，`V3:79`/`:80`）。
     */
    public boolean delivered;
    public String receiverName;
    public String receiverPhone;
    public Long signatureAttachmentId;
    public BigDecimal paidAmount;
    public Integer warrantyMonths;
    public LocalDate warrantyEndAt;
}
