package com.wxxm.service.report;

import com.wxxm.common.TimeFormats;
import com.wxxm.entity.Device;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.QcCheck;
import com.wxxm.entity.QuoteItem;
import com.wxxm.entity.QuoteVersion;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.QcCheckMapper;
import com.wxxm.mapper.QuoteItemMapper;
import com.wxxm.mapper.QuoteVersionMapper;
import com.wxxm.service.quote.AmountCalculator;
import com.wxxm.vo.QcItemRow;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 报告快照组装（`docs/api/endpoints-qc-report.md §2` 的 `snapshot_json` 字段清单、`07 §4.5 R-I2`）。
 *
 * <p><b>字段全集且仅此</b>（多一个键就是缺陷，`content_hash` 会随之变化）：
 * <pre>
 * specVersion, reportNo, versionNo, templateCode, templateVersion,
 * orderId, orderNo, customerId, deviceId, deviceBrand, deviceModel, deviceSn,
 * diagnosis{revisionId, revisionNo, faultType, result, symptom, rootCause, suggestedAction},
 * quote{versionId?, versionNo?, amountNet?, taxAmount?, amountGross?},   // NFF 单省略整块
 * repairNote?, parts[{partId, name, unit, qty, unitPrice}],
 * qc{checkId?, roundNo?, result?, items[{checkCode, checkName, expected, actual, conclusion}]},
 * delivery{deliveredAt?, receiverName?, inspectionFee, paidAmount?, warrantyMonths?, warrantyEndAt?},
 * generatedBy, generatedAt
 * </pre>
 *
 * <p>四条与"哈希稳定性"直接相关的实现约束（破了就必然 `content_hash` 漂移）：
 * <ol>
 *   <li>金额一律 {@link AmountCalculator#money} → **字符串 + 2 位小数**；</li>
 *   <li>时间一律 {@link TimeFormats#iso}（含毫秒与 `+08:00`）/ {@link TimeFormats#date}；</li>
 *   <li>`parts` 按**报价行序**、`qc.items` 按**录入序**（`id ASC`）——**不排序**，顺序本身是信息；</li>
 *   <li>**禁止**写入内部备注 / 审批意见 / 成本价：快照会随 `GET /reports/{id}/content` 对客户出网。</li>
 * </ol>
 *
 * <p>`qc.result` / `conclusion` 在快照里用**字符串码**而非 `0/1/2`：快照是对客户出网的报告正文，
 * 出网枚举一律字符串（`api-spec §1`）。首版决定，写在此处备查。
 */
@Component
public class ReportSnapshotBuilder {

    /** 快照结构版本；结构一旦变更必须升版，否则旧快照无法复算。 */
    public static final String SPEC_VERSION = "1";

    private final DeviceMapper deviceMapper;
    private final DiagnosisRevisionMapper diagnosisRevisionMapper;
    private final QuoteVersionMapper quoteVersionMapper;
    private final QuoteItemMapper quoteItemMapper;
    private final QcCheckMapper qcCheckMapper;

    public ReportSnapshotBuilder(DeviceMapper deviceMapper,
                                 DiagnosisRevisionMapper diagnosisRevisionMapper,
                                 QuoteVersionMapper quoteVersionMapper,
                                 QuoteItemMapper quoteItemMapper,
                                 QcCheckMapper qcCheckMapper) {
        this.deviceMapper = deviceMapper;
        this.diagnosisRevisionMapper = diagnosisRevisionMapper;
        this.quoteVersionMapper = quoteVersionMapper;
        this.quoteItemMapper = quoteItemMapper;
        this.qcCheckMapper = qcCheckMapper;
    }

    /**
     * 实时聚合输入（**只有显式给出追溯 id 才聚合对应块**，不用"当前指针"猜）。
     *
     * @param reportNo            报告号
     * @param versionNo           版本号
     * @param templateCode        `NORMAL` / `NFF`
     * @param templateVersion     模板版本（首版常量 `v1`）
     * @param order               工单
     * @param diagnosisRevisionId 诊断版本 id（可空）
     * @param quoteVersionId      已确认报价版本 id（可空；NFF 单必须为 NULL）
     * @param qcCheckId           质检轮次 id（可空；NFF 单必须为 NULL）
     * @param delivery            交付信息（未交付传 {@link DeliveryInput#empty()}，不可为 null）
     * @param generatedBy         生成人 username
     * @param generatedAt         生成时间（服务端赋值）
     */
    public record Context(String reportNo,
                          int versionNo,
                          String templateCode,
                          String templateVersion,
                          RepairOrder order,
                          Long diagnosisRevisionId,
                          Long quoteVersionId,
                          Long qcCheckId,
                          DeliveryInput delivery,
                          String generatedBy,
                          LocalDateTime generatedAt) {
    }

    /**
     * 交付信息（`DELIVER` 自动草稿时**由动作上下文传入**：此刻 `repair_order.delivered_*` 还没落库，
     * 读库会拿到空值，快照就会漏掉交付块）。
     *
     * @param deliveredAt    交付时间（可空）
     * @param receiverName   签收人（可空）
     * @param paidAmount     实收金额（可空）
     * @param warrantyMonths 质保月数（可空）
     * @param warrantyEndAt  质保到期日（可空）
     */
    public record DeliveryInput(LocalDateTime deliveredAt,
                                String receiverName,
                                BigDecimal paidAmount,
                                Integer warrantyMonths,
                                LocalDate warrantyEndAt) {

        /**
         * 未交付的空交付块。
         *
         * @return 全空输入
         */
        public static DeliveryInput empty() {
            return new DeliveryInput(null, null, null, null, null);
        }
    }

    /**
     * 组装快照字段表（**只读库、不写库**）。
     *
     * @param ctx 聚合上下文
     * @return 字段表（可直接交给 {@link ReportSnapshotCanonicalizer#of}）
     */
    public Map<String, Object> build(Context ctx) {
        RepairOrder order = ctx.order();
        Device device = order.deviceId == null ? null : deviceMapper.findActiveById(order.deviceId);

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("specVersion", SPEC_VERSION);
        snapshot.put("reportNo", ctx.reportNo());
        snapshot.put("versionNo", ctx.versionNo());
        snapshot.put("templateCode", ctx.templateCode());
        snapshot.put("templateVersion", ctx.templateVersion());
        snapshot.put("orderId", order.id);
        snapshot.put("orderNo", order.orderNo);
        snapshot.put("customerId", order.customerId);
        snapshot.put("deviceId", order.deviceId);
        snapshot.put("deviceBrand", device == null ? null : device.brand);
        snapshot.put("deviceModel", device == null ? null : device.model);
        snapshot.put("deviceSn", device == null ? null : device.sn);

        Map<String, Object> diagnosis = buildDiagnosis(ctx.diagnosisRevisionId());
        if (!diagnosis.isEmpty()) {
            snapshot.put("diagnosis", diagnosis);
        }
        Map<String, Object> quote = buildQuote(ctx.quoteVersionId());
        if (!quote.isEmpty()) {
            snapshot.put("quote", quote);
        }
        snapshot.put("repairNote", order.repairNote);

        List<Map<String, Object>> parts = buildParts(ctx.quoteVersionId());
        if (!parts.isEmpty()) {
            snapshot.put("parts", parts);
        }
        Map<String, Object> qc = buildQc(ctx.qcCheckId());
        if (!qc.isEmpty()) {
            snapshot.put("qc", qc);
        }
        snapshot.put("delivery", buildDelivery(ctx.delivery()));
        snapshot.put("generatedBy", ctx.generatedBy());
        snapshot.put("generatedAt", TimeFormats.iso(ctx.generatedAt()));
        return snapshot;
    }

    /**
     * 诊断块（`09 §1.7` 第 4 条：空值省略键）。
     *
     * @param revisionId 诊断版本 id（可空）
     * @return 诊断块；无诊断时返回空 map（调用方省略整块）
     */
    private Map<String, Object> buildDiagnosis(Long revisionId) {
        Map<String, Object> block = new LinkedHashMap<>();
        if (revisionId == null) {
            return block;
        }
        DiagnosisRevision revision = diagnosisRevisionMapper.findById(revisionId);
        if (revision == null) {
            return block;
        }
        block.put("revisionId", revision.id);
        block.put("revisionNo", revision.revisionNo);
        block.put("faultType", revision.faultType);
        block.put("result", com.wxxm.service.order.OrderService.resultLabel(revision.result));
        block.put("symptom", revision.symptom);
        block.put("rootCause", revision.rootCause);
        block.put("suggestedAction", revision.suggestedAction);
        return block;
    }

    /**
     * 报价块（NFF 单没有报价 → 省略整块，不是写空对象）。
     *
     * @param quoteVersionId 已确认报价版本 id（可空）
     * @return 报价块；无报价时返回空 map
     */
    private Map<String, Object> buildQuote(Long quoteVersionId) {
        Map<String, Object> block = new LinkedHashMap<>();
        if (quoteVersionId == null) {
            return block;
        }
        QuoteVersion version = quoteVersionMapper.findById(quoteVersionId);
        if (version == null) {
            return block;
        }
        block.put("versionId", version.id);
        block.put("versionNo", version.versionNo);
        block.put("amountNet", AmountCalculator.money(version.amountNet));
        block.put("taxAmount", AmountCalculator.money(version.taxAmount));
        block.put("amountGross", AmountCalculator.money(version.amountGross));
        return block;
    }

    /**
     * 配件明细（`parts`）：取报价里**有 `partId` 的行**，**保持报价行序**（不按 `partId` 排序）。
     *
     * @param quoteVersionId 报价版本 id（可空）
     * @return 配件数组；无配件时返回空列表（调用方省略该键）
     */
    private List<Map<String, Object>> buildParts(Long quoteVersionId) {
        List<Map<String, Object>> parts = new ArrayList<>();
        if (quoteVersionId == null) {
            return parts;
        }
        for (QuoteItem item : quoteItemMapper.findByVersion(quoteVersionId)) {
            if (item.partId == null) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("partId", item.partId);
            entry.put("name", item.nameSnapshot);
            entry.put("unit", item.unitSnapshot);
            entry.put("qty", AmountCalculator.money(item.qty));
            entry.put("unitPrice", AmountCalculator.money(item.unitPrice));
            parts.add(entry);
        }
        return parts;
    }

    /**
     * 质检块（`items` 按录入序 `id ASC`，不排序）。
     *
     * @param qcCheckId 质检轮次 id（可空）
     * @return 质检块；无轮次时返回空 map
     */
    private Map<String, Object> buildQc(Long qcCheckId) {
        Map<String, Object> block = new LinkedHashMap<>();
        if (qcCheckId == null) {
            return block;
        }
        QcCheck check = qcCheckMapper.findById(qcCheckId);
        if (check == null) {
            return block;
        }
        block.put("checkId", check.id);
        block.put("roundNo", check.roundNo);
        block.put("result", com.wxxm.service.qc.QcResultDeriver.label(check.result));
        List<Map<String, Object>> items = new ArrayList<>();
        for (QcItemRow row : qcCheckMapper.findItems(qcCheckId)) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("checkCode", row.checkCode);
            entry.put("checkName", row.checkName);
            entry.put("expected", row.expected);
            entry.put("actual", row.actual);
            entry.put("conclusion", com.wxxm.service.qc.QcResultDeriver.conclusionLabel(row.conclusion));
            items.add(entry);
        }
        if (!items.isEmpty()) {
            block.put("items", items);
        }
        return block;
    }

    /**
     * 交付块（`inspectionFee` **恒存在**：它是服务端常量派生的应收构成项，不是"可有可无的补充"）。
     *
     * @param delivery 交付输入（可空，按未交付处理）
     * @return 交付块
     */
    private Map<String, Object> buildDelivery(DeliveryInput delivery) {
        DeliveryInput input = delivery == null ? DeliveryInput.empty() : delivery;
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("deliveredAt", TimeFormats.iso(input.deliveredAt()));
        block.put("receiverName", input.receiverName());
        block.put("inspectionFee", AmountCalculator.money(com.wxxm.service.order.OrderActionService.INSPECTION_FEE));
        block.put("paidAmount", input.paidAmount() == null ? null : AmountCalculator.money(input.paidAmount()));
        block.put("warrantyMonths", input.warrantyMonths());
        block.put("warrantyEndAt", TimeFormats.date(input.warrantyEndAt()));
        return block;
    }
}
