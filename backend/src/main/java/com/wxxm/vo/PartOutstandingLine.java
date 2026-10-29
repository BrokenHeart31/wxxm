package com.wxxm.vo;

/**
 * 释放响应里的"仍未结预留"行（契约 `endpoints-quote-part §12 ⑩`）。
 *
 * <p>数量出网为 **2 位小数字符串**：`OutstandingPartRow` 直接序列化会把 `1.00` 写成 `1.0`，
 * 与全项目"金额/数量字符串"口径不一致，故单独投影一层。
 *
 * @param partId      配件 id
 * @param outstanding 未结预留（台账聚合 `2−3−4`）
 */
public record PartOutstandingLine(long partId, String outstanding) {
}
