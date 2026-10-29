package com.wxxm.vo;

import java.time.LocalDateTime;

/**
 * `GET /api/orders` 的**库内投影行**（MyBatis 结果映射用，不直接出网）。
 *
 * <p>拆成"库内行 + 出网 record"两段的原因：库里的 `customer.phone` 是**明文**，而 `created_at` 是
 * `LocalDateTime`；出网必须脱敏 + 格式化成 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`。
 * 两件事都在 `OrderQueryService` 里做，避免"忘了某个列表端点"造成明文手机号漏出（`api-spec §1` 脱敏）。
 */
public class OrderListRow {

    public Long orderId;
    public String orderNo;
    public Integer status;
    public String customerName;
    /** 明文手机号，**只在服务内存里存在**，出网前必须脱敏。 */
    public String customerPhone;
    public String deviceBrand;
    public String deviceModel;
    public String deviceSn;
    public Long branchId;
    public LocalDateTime createdAt;
    public LocalDateTime deliveredAt;
    public Integer warrantyStatus;
}
