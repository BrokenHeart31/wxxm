package com.wxxm.domain.aftersales;

/**
 * 售后事件动作码（契约 `docs/api/endpoints-qc-report.md §7 ④`；边表 `09 §4.9`）。
 *
 * <p>与 {@link com.wxxm.domain.order.OrderAction} 同构的纪律（`ADR-0031`）：**动作码是唯一入口**，
 * 客户端传 `action`，**不传** `targetStatus`；每个动作唯一确定 `(from → to)`；
 * `CLOSE` / `REJECT` 各覆盖两条起边，`(from)` 由服务端当前状态给出，客户端无从选择。
 *
 * <p>`event_type` 不在这里：售后事件**不写** `order_status_log`（`11 §2.4 ③`：`event_type=5` P2 不产生），
 * 唯一写流水的是 `REWORK` 的 `CLOSE` 派生的新单（写 `event_type=1` 建单流水）。
 */
public enum CaseAction {

    /** 受理：`OPEN → PROCESSING`。 */
    START("START", false, false),
    /** 转待客户：`PROCESSING → WAIT_CUSTOMER`。 */
    WAIT("WAIT", false, false),
    /** 客户回复后恢复：`WAIT_CUSTOMER → PROCESSING`。 */
    RESUME("RESUME", false, false),
    /** 关闭：`PROCESSING|WAIT_CUSTOMER → CLOSED`，必须 `closeNote`（`ck_asc_closed`）。 */
    CLOSE("CLOSE", false, true),
    /** 拒绝：`OPEN|PROCESSING → REJECTED`，必须 `reason`（不改 `reason` 列，只记日志）。 */
    REJECT("REJECT", true, false);

    private final String code;
    private final boolean reasonRequired;
    private final boolean closeNoteRequired;

    CaseAction(String code, boolean reasonRequired, boolean closeNoteRequired) {
        this.code = code;
        this.reasonRequired = reasonRequired;
        this.closeNoteRequired = closeNoteRequired;
    }

    /** 动作码串（出网 / 日志）。 */
    public String getCode() {
        return code;
    }

    /** `REJECT` 必填 `reason`（1~500）。 */
    public boolean isReasonRequired() {
        return reasonRequired;
    }

    /** `CLOSE` 必填 `closeNote`（1~500）。 */
    public boolean isCloseNoteRequired() {
        return closeNoteRequired;
    }

    /**
     * 解析动作码（大小写不敏感，拒绝空白）。
     *
     * @param raw 客户端传值
     * @return 动作
     * @throws IllegalArgumentException 不在闭集内（由调用方翻成 `400`）
     */
    public static CaseAction parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("action 必填");
        }
        String trimmed = raw.trim().toUpperCase(java.util.Locale.ROOT);
        for (CaseAction action : values()) {
            if (action.code.equals(trimmed)) {
                return action;
            }
        }
        throw new IllegalArgumentException("action 只能是 START / WAIT / RESUME / CLOSE / REJECT");
    }
}
