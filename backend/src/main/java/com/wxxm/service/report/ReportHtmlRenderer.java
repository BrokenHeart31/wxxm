package com.wxxm.service.report;

import tools.jackson.databind.JsonNode;

/**
 * 报告正文渲染（`docs/api/endpoints-qc-report.md §5`）。
 *
 * <p><b>唯一输入是快照</b>（`report_version.snapshot_json`）：本类**不注入任何 mapper**，
 * 也不接受工单/诊断/报价对象。这条约束就是 `R-I4` 的实现——报告正文不可能"反映最新业务数据"，
 * 因为渲染器根本拿不到它。
 *
 * <p>首版只出 HTML（PDF 后置，`07 §9` U4 `[假设-D]`）。所有文本经 {@link #escape} 转义：
 * 快照里有客户提供的 `receiverName` 与故障描述派生的文本，不转义就是 XSS 面。
 */
public final class ReportHtmlRenderer {

    private ReportHtmlRenderer() {
    }

    /**
     * 渲染完整 HTML 文档。
     *
     * @param snapshot 快照树（`snapshot_json` 反序列化结果，非空）
     * @param reportNo 报告号（与快照内的 `reportNo` 一致）
     * @param status   1 草稿 / 2 已签发 / 3 已作废
     * @return HTML 文档
     */
    public static String render(JsonNode snapshot, String reportNo, int status) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n<meta charset=\"utf-8\"/>\n")
                .append("<title>").append(escape(reportNo)).append(" 维修报告</title>\n")
                .append("<style>")
                .append("body{font-family:sans-serif;margin:24px;color:#222;}")
                .append("h1{font-size:20px;}h2{font-size:15px;margin-top:20px;border-bottom:1px solid #ddd;}")
                .append("table{border-collapse:collapse;width:100%;margin-top:8px;}")
                .append("th,td{border:1px solid #ddd;padding:6px;font-size:13px;text-align:left;}")
                .append("th{background:#f5f5f5;}")
                .append(".meta{color:#666;font-size:12px;}")
                .append("</style>\n</head>\n<body>\n");

        sb.append("<h1>维修报告 ").append(escape(reportNo)).append("</h1>\n");
        sb.append("<p class=\"meta\">报告状态：").append(escape(statusLabel(status)))
                .append("　版本：").append(escape(text(snapshot, "versionNo")))
                .append("　模板：").append(escape(text(snapshot, "templateCode")))
                .append("(").append(escape(text(snapshot, "templateVersion"))).append(")")
                .append("</p>\n");

        appendOrderBlock(sb, snapshot);
        appendDiagnosisBlock(sb, snapshot);
        appendQuoteBlock(sb, snapshot);
        appendPartsBlock(sb, snapshot);
        appendQcBlock(sb, snapshot);
        appendDeliveryBlock(sb, snapshot);

        sb.append("<p class=\"meta\">生成人：").append(escape(text(snapshot, "generatedBy")))
                .append("　生成时间：").append(escape(text(snapshot, "generatedAt")))
                .append("</p>\n");
        sb.append("</body>\n</html>\n");
        return sb.toString();
    }

    private static void appendOrderBlock(StringBuilder sb, JsonNode snapshot) {
        sb.append("<h2>工单与设备</h2>\n<table>\n");
        row(sb, "工单号", text(snapshot, "orderNo"));
        row(sb, "设备品牌", text(snapshot, "deviceBrand"));
        row(sb, "设备型号", text(snapshot, "deviceModel"));
        row(sb, "设备序列号", text(snapshot, "deviceSn"));
        sb.append("</table>\n");
    }

    private static void appendDiagnosisBlock(StringBuilder sb, JsonNode snapshot) {
        JsonNode diagnosis = child(snapshot, "diagnosis");
        if (!hasContent(diagnosis)) {
            return;
        }
        sb.append("<h2>诊断</h2>\n<table>\n");
        row(sb, "诊断版本", text(diagnosis, "revisionNo"));
        row(sb, "故障类型", text(diagnosis, "faultType"));
        row(sb, "诊断结论", text(diagnosis, "result"));
        row(sb, "故障现象", text(diagnosis, "symptom"));
        row(sb, "根本原因", text(diagnosis, "rootCause"));
        row(sb, "建议处置", text(diagnosis, "suggestedAction"));
        sb.append("</table>\n");
    }

    private static void appendQuoteBlock(StringBuilder sb, JsonNode snapshot) {
        JsonNode quote = child(snapshot, "quote");
        if (!hasContent(quote)) {
            return;
        }
        sb.append("<h2>报价</h2>\n<table>\n");
        row(sb, "报价版本", text(quote, "versionNo"));
        row(sb, "折后净额", text(quote, "amountNet"));
        row(sb, "税额", text(quote, "taxAmount"));
        row(sb, "应付总额", text(quote, "amountGross"));
        sb.append("</table>\n");
    }

    private static void appendPartsBlock(StringBuilder sb, JsonNode snapshot) {
        JsonNode parts = child(snapshot, "parts");
        if (parts == null || !parts.isArray() || parts.size() == 0) {
            return;
        }
        sb.append("<h2>更换配件</h2>\n<table>\n<tr><th>名称</th><th>单位</th><th>数量</th><th>单价</th></tr>\n");
        for (JsonNode part : parts) {
            sb.append("<tr><td>").append(escape(text(part, "name")))
                    .append("</td><td>").append(escape(text(part, "unit")))
                    .append("</td><td>").append(escape(text(part, "qty")))
                    .append("</td><td>").append(escape(text(part, "unitPrice")))
                    .append("</td></tr>\n");
        }
        sb.append("</table>\n");
    }

    private static void appendQcBlock(StringBuilder sb, JsonNode snapshot) {
        JsonNode qc = child(snapshot, "qc");
        if (!hasContent(qc)) {
            return;
        }
        sb.append("<h2>质检</h2>\n<p>轮次：").append(escape(text(qc, "roundNo")))
                .append("　结论：").append(escape(text(qc, "result"))).append("</p>\n");
        JsonNode items = child(qc, "items");
        if (items != null && items.isArray() && items.size() > 0) {
            sb.append("<table>\n<tr><th>检查项</th><th>标准</th><th>实测</th><th>结论</th></tr>\n");
            for (JsonNode item : items) {
                sb.append("<tr><td>").append(escape(text(item, "checkName")))
                        .append("</td><td>").append(escape(text(item, "expected")))
                        .append("</td><td>").append(escape(text(item, "actual")))
                        .append("</td><td>").append(escape(text(item, "conclusion")))
                        .append("</td></tr>\n");
            }
            sb.append("</table>\n");
        }
    }

    private static void appendDeliveryBlock(StringBuilder sb, JsonNode snapshot) {
        JsonNode delivery = child(snapshot, "delivery");
        if (delivery == null || !delivery.isObject()) {
            return;
        }
        sb.append("<h2>交付与质保</h2>\n<table>\n");
        row(sb, "交付时间", text(delivery, "deliveredAt"));
        row(sb, "签收人", text(delivery, "receiverName"));
        row(sb, "检测费", text(delivery, "inspectionFee"));
        row(sb, "实收金额", text(delivery, "paidAmount"));
        row(sb, "质保月数", text(delivery, "warrantyMonths"));
        row(sb, "质保到期日", text(delivery, "warrantyEndAt"));
        sb.append("</table>\n");
    }

    private static void row(StringBuilder sb, String label, String value) {
        sb.append("<tr><th>").append(escape(label)).append("</th><td>")
                .append(escape(value == null ? "-" : value)).append("</td></tr>\n");
    }

    /**
     * 取子对象（缺失 / `null` / 非对象 一律返回 null）。
     *
     * @param parent 父节点（可空）
     * @param field  字段名
     * @return 子节点；不可用时返回 null
     */
    private static JsonNode child(JsonNode parent, String field) {
        if (parent == null || parent.isMissingNode() || !parent.isObject()) {
            return null;
        }
        JsonNode value = parent.get(field);
        return value == null || value.isNull() || value.isMissingNode() ? null : value;
    }

    /** 子对象是否"有内容"（存在、是对象、且至少一个键）。 */
    private static boolean hasContent(JsonNode node) {
        return node != null && node.isObject() && node.size() > 0;
    }

    /**
     * 读一个文本字段（缺失 / `null` / 非标量一律返回 null，渲染层统一显示 `-`）。
     *
     * @param node  父节点
     * @param field 字段名
     * @return 文本；不可用时返回 null
     */
    private static String text(JsonNode node, String field) {
        JsonNode value = child(node, field);
        if (value == null) {
            return null;
        }
        return value.isTextual() ? value.asString() : value.toString();
    }

    /**
     * HTML 转义（`&`/`<`/`>`/`"`/`'`）。
     *
     * @param value 原文（可空）
     * @return 转义结果；null / 空串返回空串
     */
    static String escape(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 报告状态码 → 出网字符串码（`reportStatus` 枚举：`DRAFT`/`ISSUED`/`VOID`）。
     *
     * @param status 1/2/3
     * @return 字符串码
     */
    public static String statusLabel(int status) {
        return switch (status) {
            case 1 -> "DRAFT";
            case 2 -> "ISSUED";
            case 3 -> "VOID";
            default -> String.valueOf(status);
        };
    }
}
