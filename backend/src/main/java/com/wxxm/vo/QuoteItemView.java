package com.wxxm.vo;

import java.util.List;

/**
 * 报价明细行出网（`endpoints-quote-part.md §1 ⑩` 的 `items[]`）。
 *
 * @param lineNo    行号（1 起连续）
 * @param itemType  1 工时 / 2 配件 / 3 其他
 * @param partId    配件 id（非配件行为 null）
 * @param name      名称快照（配件行由服务端从 `part.name` 覆盖）
 * @param unit      单位快照
 * @param unitPrice 单价（2 位小数字符串）
 * @param qty       数量（2 位小数字符串）
 * @param amount    行金额（2 位小数字符串）
 */
public record QuoteItemView(int lineNo,
                            int itemType,
                            Long partId,
                            String name,
                            String unit,
                            String unitPrice,
                            String qty,
                            String amount) {
}
