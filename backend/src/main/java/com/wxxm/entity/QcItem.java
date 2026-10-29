package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `qc_item` 映射（DDL `V6__qc_report.sql` §3.19，**只插入**）。
 *
 * <p>「未录入」= 行不存在，**不造第 4 个枚举值**；两条 CHECK：
 * <ul>
 *   <li>`ck_qci_conclusion`：`conclusion IN (1,2,3)`；</li>
 *   <li>`ck_qci_fail_remark`：`conclusion=2` 时 `remark IS NOT NULL`（服务层先拦成 `400`，不吃 `3819`）。</li>
 * </ul>
 * `uk_qci_check_code(qc_check_id, check_code)` 保证同轮不重复——服务层仍先做请求内去重（`400`），
 * 让错误可读，而不是让 `1062` 冒成 `500`。
 */
public class QcItem {

    public Long id;
    public Long qcCheckId;
    /** 检查项闭集码（`CheckCodes`）。 */
    public String checkCode;
    public String checkName;
    public String expected;
    public String actual;
    /** 1 合格 / 2 不合格 / 3 待判定。 */
    public Integer conclusion;
    /** 不合格时必填（`ck_qci_fail_remark`）。 */
    public String remark;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
