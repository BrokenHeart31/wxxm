package com.wxxm.vo;

/**
 * `report_version` 的详情片段投影（`V6__qc_report.sql` §3.20）。
 */
public class ReportRefRow {

    public Long id;
    public String reportNo;
    public Integer versionNo;
    /** 1 草稿 / 2 已签发 / 3 已作废。 */
    public Integer status;
    public String contentHash;
}
