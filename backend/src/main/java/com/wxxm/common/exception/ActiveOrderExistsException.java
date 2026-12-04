package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 这台设备已经有一张未结束的维修工单（`ADR-0090` / `R115`）：**HTTP 409 + `4202`**。
 *
 * <p><b>为什么不是 400 也不是 500</b>：这是"当前状态下不能做"，不是参数错、也不是系统故障；
 * 客户端应把它当作**可解释的业务冲突**，直接把人带到那张已有工单，而不是让用户重试。
 *
 * <p><b>为什么复用 4202 不新增码</b>：`4202` 的契约本就是"重复操作，具体看 `data.reason`"，
 * 幂等键重用、并发插入冲突都在用它。新增一个码会让前端多一条分支，收益为零。
 *
 * <p><b>返回什么、不返回什么</b>：只给"已有工单的单号 + 状态 + id"，够用户判断"是不是同一台机器没结单"；
 * 不返回客户、设备、金额等字段——跨网点的账号即便撞到冲突，也不该借此读到别人单子的内容。
 */
public class ActiveOrderExistsException extends ApiException {

    /** `data.reason` 取值（前端按它分支，不解析中文文案）。 */
    public static final String REASON = "ACTIVE_ORDER_EXISTS";

    private final Object data;

    public ActiveOrderExistsException() {
        super(ApiCode.DUPLICATE_OPERATION, "这台设备有未结束的工单，请联系服务经理核对处理进度后再建单");
        data = Map.of("reason", REASON);
    }

    /**
     * @param orderId    已有活动工单 id
     * @param orderNo    已有活动工单单号（业务可见标识）
     * @param statusCode 该单当前状态码
     * @param statusLabel 该单当前状态名（人话）
     */
    public ActiveOrderExistsException(Long orderId, String orderNo, int statusCode, String statusLabel) {
        super(ApiCode.DUPLICATE_OPERATION,
                "这台设备已有一张未结束的工单（" + orderNo + "，" + statusLabel + "），请先处理完或撤销后再建单");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reason", REASON);
        payload.put("orderId", orderId);
        payload.put("orderNo", orderNo);
        payload.put("statusCode", statusCode);
        payload.put("statusLabel", statusLabel);
        this.data = payload;
    }

    /** 响应体 `data`。 */
    public Object getData() {
        return data;
    }
}
