package com.wxxm.vo;

import java.time.LocalDateTime;

/**
 * `qc_check` 轮次的库内投影行（`V6__qc_report.sql` §3.18）。
 */
public class QcRoundRow {

    public Long id;
    public Long orderId;
    public Integer roundNo;
    /** 0 进行中 / 1 通过 / 2 不通过（派生值）。 */
    public Integer result;
    public String inspector;
    public LocalDateTime checkedAt;
    public String remark;
}
