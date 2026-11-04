package com.wxxm.service.attachment.scan;

/**
 * 扫描结论的五值闭集（`T-P316` / `ADR-0069`）。
 *
 * <p><b>为什么不是 boolean</b>：`boolean clean` 会把"扫完了、没毒""引擎说有毒""引擎连不上""引擎超时"
 * "引擎回了看不懂的东西"压成两个值，调用方只能靠 {@code catch} 猜，最终必然出现
 * "扫描失败被当成没毒"的写法。五值闭集让**只有 {@link #CLEAN} 可以放行**成为类型层面的事实。
 *
 * <p>语义边界（判据必须由 provider 落实，不能由调用方推测）：
 * <ul>
 *   <li>{@link #CLEAN}：扫描**确实完成**，且引擎明确判定未发现恶意内容；</li>
 *   <li>{@link #INFECTED}：引擎**明确检出**威胁（响应里带签名名）；</li>
 *   <li>{@link #UNAVAILABLE}：连不上 / 服务未启动 / 病毒库不可用（无法开始扫描）；</li>
 *   <li>{@link #TIMEOUT}：扫描超过配置的明确时限（连接后无响应、整体超时）；</li>
 *   <li>{@link #ERROR}：协议异常、响应为空或无法解析、扫描中途流异常等**不可信结果**。</li>
 * </ul>
 *
 * <p>除 {@link #CLEAN} 外的任何值都**必须**阻止附件入库（fail-closed）。
 */
public enum ScanStatus {

    /** 扫描完成且未发现恶意内容（**唯一可放行值**）。 */
    CLEAN,

    /** 明确检出威胁。 */
    INFECTED,

    /** 扫描服务不可用（连接失败 / 未启动 / 病毒库不可用）。 */
    UNAVAILABLE,

    /** 扫描超时。 */
    TIMEOUT,

    /** 协议异常 / 空响应 / 无法解析 / 其他不可信结果。 */
    ERROR;

    /**
     * 是否可放行。
     *
     * @return 仅 {@link #CLEAN} 为 true
     */
    public boolean allowsStorage() {
        return this == CLEAN;
    }
}
