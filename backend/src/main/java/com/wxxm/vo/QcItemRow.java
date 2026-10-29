package com.wxxm.vo;

/**
 * `qc_item` 的库内投影（`V6__qc_report.sql` §3.19）；报告快照的"质检结论"要素用。
 */
public class QcItemRow {

    public Long id;
    public Long qcCheckId;
    public String checkCode;
    public String checkName;
    public String expected;
    public String actual;
    /** 1 合格 / 2 不合格 / 3 待判定。 */
    public Integer conclusion;
    public String remark;
}
