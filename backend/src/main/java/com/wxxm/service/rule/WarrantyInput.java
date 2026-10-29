package com.wxxm.service.rule;

import java.time.LocalDate;
import java.util.List;

/**
 * 保修规则的输入（`T-P106`）。
 *
 * <p>**输入只用 DDL 真实存在的列**（`11 §4.2` 硬要求）：
 * `device.purchase_date`（`V2:53`）、`device.warranty_months`（`V2:55`）、
 * `device.purchase_channel`（`V2:54`），外加"是否已有 `approval_record(biz_type=4, decision=1)`"。
 *
 * @param purchaseDate       购买日期（可空 = 未录入）
 * @param warrantyMonths     质保月数（可空 = 政策缺失）
 * @param purchaseChannel    购买渠道（可空 = 未核验）
 * @param today              判定基准日（**必须由调用方注入**，绝不在引擎内部 `LocalDate.now()`，
 *                           否则单测会随日期漂移而随机变红）
 * @param hasWaiverApproval  是否已存在 `biz_type=4 AND decision=1` 的审批（超保时据此判 `W-07`）
 */
public record WarrantyInput(LocalDate purchaseDate,
                            Integer warrantyMonths,
                            String purchaseChannel,
                            LocalDate today,
                            boolean hasWaiverApproval) {

    /** 归一化：`today` 缺失时抛错（引擎不接受"用系统时钟兜底"，那会让结果不可复现）。 */
    public WarrantyInput {
        if (today == null) {
            throw new IllegalArgumentException("today 必须显式注入");
        }
    }
}
