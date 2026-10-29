package com.wxxm.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * `quote_item` 映射（DDL `V4__diagnosis_quote.sql` §3.15）。
 *
 * <p>只有 `DRAFT` 版本的明细可改（`trg_quote_item_bu/bd` 用"非 DRAFT 即冻结"判据），
 * 因此覆盖草稿时的 `DELETE` + 重插**只能发生在 `status=1` 的父版本上**。
 */
public class QuoteItem {

    public Long id;
    public Long quoteVersionId;
    /** 行号，1 起连续（`uk_qi_version_line`）。 */
    public Integer lineNo;
    /** 1 工时 / 2 配件 / 3 其他。 */
    public Integer itemType;
    /** 配件行必填（`ck_qi_part`）。 */
    public Long partId;
    /** 名称快照（配件行由服务端从 `part.name` 覆盖，`C3`）。 */
    public String nameSnapshot;
    public String unitSnapshot;
    public BigDecimal unitPrice;
    public BigDecimal qty;
    /** `HALF_UP(unit_price × qty, 2)`。 */
    public BigDecimal amount;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
