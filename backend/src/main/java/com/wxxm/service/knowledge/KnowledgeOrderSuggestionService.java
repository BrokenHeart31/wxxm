package com.wxxm.service.knowledge;

import com.wxxm.common.exception.NotFoundException;
import com.wxxm.entity.Device;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.vo.KnowledgeOrderSuggestionVO;
import com.wxxm.vo.KnowledgeSearchResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 工单详情里的知识助手（`T-P403` 二轮 / 设计 33 §5）。
 *
 * <p><b>两条硬边界</b>：
 * <ol>
 *   <li><b>数据权限</b>：先过 {@link OrderAccessGuard#requireRead}——能看工单才谈得上"围绕这张单检索"。
 *       只校验 {@code kb:read} 不校验工单，等于用知识库接口做了工单枚举；</li>
 *   <li><b>隐私</b>：拼给 embedding 的只有设备与故障文本，**客户姓名/手机号/地址/序列号一律不进去**，
 *       而且还要再过一遍 {@link Desensitizer} 兜底（故障描述是自由文本，客户可能自己写了手机号）。</li>
 * </ol>
 *
 * <p><b>只是检索</b>：不判断是否在保、不生成结论、不改工单任何状态。界面必须区分
 * "检索到的原始资料"与"（P5 才有的）AI 建议"。
 */
@Service
public class KnowledgeOrderSuggestionService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeOrderSuggestionService.class);
    private static final int MAX_QUERY = 500;
    private static final int FAULT_PART = 120;
    private static final int SYMPTOM_PART = 100;

    private final RepairOrderMapper orderMapper;
    private final DeviceMapper deviceMapper;
    private final DiagnosisRevisionMapper diagnosisMapper;
    private final OrderAccessGuard accessGuard;
    private final KnowledgeSearchService searchService;
    private final Desensitizer desensitizer;

    public KnowledgeOrderSuggestionService(RepairOrderMapper orderMapper, DeviceMapper deviceMapper,
                                           DiagnosisRevisionMapper diagnosisMapper, OrderAccessGuard accessGuard,
                                           KnowledgeSearchService searchService, Desensitizer desensitizer) {
        this.orderMapper = orderMapper;
        this.deviceMapper = deviceMapper;
        this.diagnosisMapper = diagnosisMapper;
        this.accessGuard = accessGuard;
        this.searchService = searchService;
        this.desensitizer = desensitizer;
    }

    /**
     * 围绕一张工单检索知识。
     *
     * @param orderId    工单 id
     * @param query      技师改写后的查询（可空 → 用系统生成的）
     * @param docTypes   资料类型过滤（可空）
     * @param topK       条数（可空）
     * @param applyScope 是否按工单品牌/型号过滤（默认 true）
     * @param principal  当前主体（用于工单数据权限）
     * @return 上下文 + 结果
     */
    public KnowledgeOrderSuggestionVO suggest(Long orderId, String query, List<Integer> docTypes,
                                              Integer topK, Boolean applyScope, AuthPrincipal principal) {
        RepairOrder order = orderMapper.findById(orderId);
        if (order == null) {
            throw new NotFoundException("工单不存在");
        }
        accessGuard.requireRead(order, principal);

        Device device = order.deviceId == null ? null : deviceMapper.findActiveById(order.deviceId);
        DiagnosisRevision diagnosis = order.currentDiagnosisRevisionId == null
                ? null : diagnosisMapper.findById(order.currentDiagnosisRevisionId);

        String brand = device == null ? null : blankToNull(device.brand);
        String model = device == null ? null : blankToNull(device.model);
        String faultType = diagnosis == null ? null : blankToNull(diagnosis.faultType);
        String faultDesc = blankToNull(order.faultDesc);
        String diagnosisText = diagnosisText(diagnosis);

        String suggested = buildQuery(brand, model, faultType, faultDesc, diagnosisText);
        String effective = query == null || query.isBlank() ? suggested : query.trim();
        if (effective.length() > MAX_QUERY) {
            effective = effective.substring(0, MAX_QUERY);
        }
        // 自由文本可能带手机号/序列号：送进模型之前统一脱敏（不依赖前端）
        Desensitizer.Result masked = desensitizer.mask(effective);
        String safeQuery = masked.text();
        if (masked.count() > 0) {
            log.info("工单知识检索：查询含个人信息特征，已脱敏 {} 处 orderId={}", masked.count(), orderId);
        }
        if (safeQuery.isBlank()) {
            safeQuery = "维修";
        }

        boolean scope = applyScope == null || applyScope;
        String filterBrand = scope ? brand : null;
        String filterModel = scope ? model : null;

        KnowledgeSearchResponse search = searchService.search(safeQuery, filterBrand, filterModel,
                docTypes, topK);

        KnowledgeOrderSuggestionVO.ContextView context = new KnowledgeOrderSuggestionVO.ContextView(
                brand, model, label(brand, model), faultType, faultDesc, diagnosisText);
        log.info("工单知识检索 orderId={} brand={} model={} scope={} queryLen={} hits={}",
                orderId, brand, model, scope, safeQuery.length(), search.hits().size());
        return new KnowledgeOrderSuggestionVO(orderId, context, suggested, safeQuery, scope, search);
    }

    private static String diagnosisText(DiagnosisRevision diagnosis) {
        if (diagnosis == null) {
            return null;
        }
        List<String> parts = new ArrayList<>(3);
        if (diagnosis.symptom != null && !diagnosis.symptom.isBlank()) {
            parts.add(diagnosis.symptom.trim());
        }
        if (diagnosis.rootCause != null && !diagnosis.rootCause.isBlank()) {
            parts.add(diagnosis.rootCause.trim());
        }
        if (diagnosis.suggestedAction != null && !diagnosis.suggestedAction.isBlank()) {
            parts.add(diagnosis.suggestedAction.trim());
        }
        return parts.isEmpty() ? null : String.join("；", parts);
    }

    /** 由工单上下文拼初始查询：品牌 + 型号 + 故障类型 + 现象 + 诊断，去重并限长。 */
    private static String buildQuery(String brand, String model, String faultType, String faultDesc,
                                     String diagnosisText) {
        List<String> parts = new ArrayList<>(5);
        if (brand != null) {
            parts.add(brand);
        }
        if (model != null) {
            parts.add(model);
        }
        if (faultType != null) {
            parts.add(faultType);
        }
        if (faultDesc != null) {
            parts.add(cut(faultDesc, FAULT_PART));
        }
        if (diagnosisText != null) {
            parts.add(cut(diagnosisText, SYMPTOM_PART));
        }
        return String.join(" ", parts).trim();
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String label(String brand, String model) {
        if (brand == null && model == null) {
            return null;
        }
        if (brand == null) {
            return model;
        }
        return model == null ? brand : brand + " " + model;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
