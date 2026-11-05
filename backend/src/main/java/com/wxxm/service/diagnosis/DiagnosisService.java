package com.wxxm.service.diagnosis;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.PageQuery;
import com.wxxm.common.RequestIds;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.dto.RepairOrderUpdate;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.Part;
import com.wxxm.entity.QuoteVersion;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.AttachmentMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.PartMapper;
import com.wxxm.mapper.QuoteVersionMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.assistant.AssistantAdoptionService;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.service.order.OrderActionGuard;
import com.wxxm.service.order.OrderService;
import com.wxxm.vo.DiagnosisCreatedResponse;
import com.wxxm.vo.DiagnosisItem;
import com.wxxm.vo.PageResult;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 诊断版本追加与查询（`T-P202`；契约 `docs/api/endpoints-order.md` §6 / §7）。
 *
 * <p>六条写纪律：
 * <ol>
 *   <li>`diagnosis_revision` **只插入**，`revision_no = MAX+1`；并发撞 `uk_dr_order_rev` → 事务内重试 1 次；</li>
 *   <li>`material_change` 由纯函数 {@link MaterialChangeDetector} 计算，**不由客户端传**；</li>
 *   <li>实质性变更且当前报价为 `SENT`/`CONFIRMED` → **同事务**置 `VOID`（`void_reason=2`）+ `quote_status=1`
 *       + 指针 NULL（`D-I4`）；</li>
 *   <li>证据附件必须**先 INSERT 诊断拿到 id 再条件改绑**，改绑行数 ≠ 请求数 → 403 + 整体回滚（`C-01`）；</li>
 *   <li>`result=NFF` 时 `qcRequired` 必须 false（`ck_dr_nff_qc`，先拦成 400），且证据 ≥1（否则 `4104`）；</li>
 *   <li>**不写 `order_status_log`**（首版口径，`§6 ⑫`）——诊断不改状态，也不冒充字段变更。</li>
 * </ol>
 *
 * <p><b>裁决留痕（主理人 2026-10-28）：`expectedVersion` 是"可选 + 传了强校验"，不是漏写。</b>
 * 契约在校验口径上自相矛盾：`§6 ④` 的请求字段表**没有** `expectedVersion`，
 * 而 `§6 ⑨` 与 `api-spec §6.1` 表又要求它（"本端点 `UPDATE repair_order` → 必须带 `expectedVersion`"）。
 * 同时满足两处的唯一写法是：**不强制客户端传，但传了就必须与库内 `version` 一致（不符 → `409`+`4106`）**，
 * 并用读到的 `order.version` 作为条件 `UPDATE` 的期望值，保证并发保护不因此失效。
 * 若后续契约修订把它定为必填，只需把 `expectedVersion == null` 的分支从"取当前版本"改成 `400`。
 */
@Service
public class DiagnosisService {

    private static final int MAX_ATTACHMENTS = 9;
    private static final int MAX_PARTS_PLAN = 50;

    private static final Set<String> ALLOWED = Set.of(
            "faultType", "result", "symptom", "rootCause", "suggestedAction", "partsPlan",
            "qcRequired", "attachmentIds", "changeSummary", "requestId", "expectedVersion",
            // P5 二轮（ADR-0075）：可选追溯字段。传了才校验/回填，不改变任何业务规则。
            "adoptionId");
    private static final Set<String> PARTS_PLAN_ALLOWED = Set.of("partId", "qty");

    private final DiagnosisRevisionMapper diagnosisRevisionMapper;
    private final RepairOrderMapper repairOrderMapper;
    private final QuoteVersionMapper quoteVersionMapper;
    private final AttachmentMapper attachmentMapper;
    private final PartMapper partMapper;
    private final OrderActionGuard actionGuard;
    private final OrderAccessGuard accessGuard;
    private final OrderService orderService;
    private final AssistantAdoptionService adoptionService;

    public DiagnosisService(DiagnosisRevisionMapper diagnosisRevisionMapper,
                            RepairOrderMapper repairOrderMapper,
                            QuoteVersionMapper quoteVersionMapper,
                            AttachmentMapper attachmentMapper,
                            PartMapper partMapper,
                            OrderActionGuard actionGuard,
                            OrderAccessGuard accessGuard,
                            OrderService orderService,
                            AssistantAdoptionService adoptionService) {
        this.diagnosisRevisionMapper = diagnosisRevisionMapper;
        this.repairOrderMapper = repairOrderMapper;
        this.quoteVersionMapper = quoteVersionMapper;
        this.attachmentMapper = attachmentMapper;
        this.partMapper = partMapper;
        this.actionGuard = actionGuard;
        this.accessGuard = accessGuard;
        this.orderService = orderService;
        this.adoptionService = adoptionService;
    }

    /**
     * 追加一个诊断版本。
     *
     * @param orderId   工单 id
     * @param rawBody   原始请求体（幂等需要原文）
     * @param idemKey   `Idempotency-Key`
     * @param principal 已认证主体
     * @return {@link DiagnosisCreatedResponse}，或幂等回放数据
     */
    @Transactional
    public Object create(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_ORDER_DIAGNOSIS, idemKey,
                "POST", "/api/orders/" + orderId + "/diagnoses", rawBody, "diagnosis_revision");
        if (ticket.replay()) {
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));

        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        OrderStatus current = OrderStatus.of(order.status);
        if (current.isTerminal()) {
            // 非迁移端点：HTTP 200 + 4102（ADR-0052 不改变本行语义）
            throw new BusinessException(ApiCode.TERMINAL_STATE, "订单已处于终态，不允许追加诊断");
        }
        if (current.getCode() >= OrderStatus.QC_PENDING.getCode()) {
            throw new BusinessException(ApiCode.ILLEGAL_TRANSITION, "当前状态不允许追加诊断（需先回退到 S30）");
        }

        String faultType = JsonBody.requiredStr(root, "faultType", 32);
        int result = parseResult(JsonBody.str(root, "result"));
        String suggestedAction = JsonBody.requiredStr(root, "suggestedAction", 500);
        String symptom = JsonBody.optionalStr(root, "symptom", 1000);
        String rootCause = JsonBody.optionalStr(root, "rootCause", 1000);
        String changeSummary = JsonBody.optionalStr(root, "changeSummary", 500);
        boolean qcRequired = JsonBody.bool(root, "qcRequired", true);
        List<Long> attachmentIds = readIds(root, "attachmentIds", MAX_ATTACHMENTS);
        String partsPlanJson = normalizePartsPlan(root);
        // 采纳草稿追溯（可选）：**先校验**，避免插入诊断版本后才发现草稿已用过
        Long adoptionId = JsonBody.longOrNull(root, "adoptionId");
        if (adoptionId != null) {
            adoptionService.validateForDiagnosis(adoptionId, orderId, principal);
        }

        // NFF 硬约束：qcRequired 必须 false（先拦成 400，避免撞 ck_dr_nff_qc 的 3819）
        if (result == 2 && qcRequired) {
            throw new BadRequestException("result=NFF 时 qcRequired 必须为 false（ck_dr_nff_qc）");
        }
        if (result == 2 && attachmentIds.isEmpty()) {
            throw new BusinessException(ApiCode.NFF_PRECONDITION, "NFF 必须提供至少 1 张故障证据附件");
        }

        // 实质性变更判定（纯函数；比对对象 = 上一版）
        DiagnosisRevision previous = diagnosisRevisionMapper.findLatest(orderId);
        boolean materialChange = MaterialChangeDetector.isMaterialChange(
                previous == null ? null : previous.faultType,
                previous == null ? null : previous.result,
                previous == null ? null : previous.suggestedAction,
                previous == null ? null : previous.partsPlanJson,
                faultType, result, suggestedAction, partsPlanJson);
        if (current == OrderStatus.REPAIRING && materialChange) {
            // D-I5：S40 只允许非实质性更正
            throw new BusinessException(ApiCode.ILLEGAL_TRANSITION, "S40 只允许非实质性更正（D-I5）");
        }

        // 版本号：MAX+1；并发撞 uk_dr_order_rev → 重试 1 次
        int revisionNo = diagnosisRevisionMapper.findMaxRevisionNo(orderId) + 1;
        DiagnosisRevision revision = new DiagnosisRevision();
        revision.orderId = orderId;
        revision.revisionNo = revisionNo;
        revision.faultType = faultType;
        revision.result = result;
        revision.symptom = symptom;
        revision.rootCause = rootCause;
        revision.suggestedAction = suggestedAction;
        revision.partsPlanJson = partsPlanJson;
        revision.qcRequired = qcRequired ? 1 : 0;
        revision.materialChange = materialChange ? 1 : 0;
        revision.changeSummary = changeSummary;
        revision.supersedesId = previous == null ? null : previous.id;
        revision.createdBy = AuditActor.current();
        try {
            diagnosisRevisionMapper.insert(revision);
        } catch (DataIntegrityViolationException duplicate) {
            // uk_dr_order_rev 冲突：事务内重算 revision_no 重试 1 次；仍冲突 → 409 + 4202
            DiagnosisRevision latest = diagnosisRevisionMapper.findLatest(orderId);
            revision.revisionNo = (latest == null ? 0 : latest.revisionNo) + 1;
            revision.supersedesId = latest == null ? null : latest.id;
            try {
                diagnosisRevisionMapper.insert(revision);
            } catch (DataIntegrityViolationException again) {
                throw new ConcurrentInsertConflictException("并发提交诊断冲突，请重新获取订单详情后重试");
            }
        }

        // 证据改绑：biz_id ∈ {0, order.id} → 本版 id；行数不符 → 403
        if (!attachmentIds.isEmpty()) {
            int affected = attachmentMapper.rebindToRevision(attachmentIds, revision.id, orderId,
                    AuditActor.current(), AuditActor.current());
            if (affected != attachmentIds.size()) {
                throw new ForbiddenException("附件不存在、不属于当前用户或已被其它诊断版本占用");
            }
        }

        // 实质性变更：同事务作废当前 SENT/CONFIRMED 报价（D-I4）
        boolean quoteVoided = false;
        Integer newQuoteStatus = null;
        boolean clearPointer = false;
        if (materialChange) {
            QuoteVersion active = quoteVersionMapper.findActive(orderId);
            if (active != null && active.status != null && (active.status == 2 || active.status == 3)) {
                int voided = quoteVersionMapper.voidOneShot(active.id, 2, AuditActor.current());
                if (voided == 1) {
                    quoteVoided = true;
                    newQuoteStatus = 1;
                    clearPointer = true;
                }
            }
        }

        // 指针更新（条件 UPDATE；0 行 → 409/4106）
        Integer expectedVersion = JsonBody.intOrNull(root, "expectedVersion");
        int baseVersion = expectedVersion == null ? safeVersion(order) : expectedVersion;
        if (expectedVersion != null && expectedVersion != safeVersion(order)) {
            throw ConflictException.staleVersion(safeVersion(order));
        }
        RepairOrderUpdate update = new RepairOrderUpdate();
        update.id = orderId;
        update.expectedVersion = baseVersion;
        update.actor = AuditActor.current();
        update.currentDiagnosisRevisionId = revision.id;
        update.quoteStatus = newQuoteStatus;
        update.clearQuotePointer = clearPointer;
        int affected = repairOrderMapper.applyUpdate(update);
        if (affected != 1) {
            throw ConflictException.staleVersion(currentVersionOf(orderId));
        }

        // P5 二轮（ADR-0075）：可选回填"该诊断使用了哪条 AI 采纳草稿"。
        // 同事务：回填失败（已用过/跨工单）→ 整体回滚，不产生"草稿被重复使用"的痕迹。
        if (adoptionId != null) {
            adoptionService.applyToDiagnosis(adoptionId, orderId, revision.id, principal);
        }

        DiagnosisCreatedResponse response = new DiagnosisCreatedResponse(revision.id, revision.revisionNo,
                revision.materialChange, quoteVoided, current.getCode(),
                clearPointer ? null : order.currentQuoteVersionId);
        actionGuard.succeed(ticket, response, "diagnosis_revision", revision.id);
        return response;
    }

    /**
     * 诊断版本列表（`GET /api/orders/{id}/diagnoses`）。
     *
     * <p>排序：**`revision_no ASC`**（`endpoints-order.md §7` 尾注"排序例外（第二处）"，
     * 主理人 2026-10-28 裁决：契约唯一权威，任务书原写的 `DESC` 是笔误，已按契约改回）。
     *
     * @param orderId   工单 id
     * @param current   页码
     * @param size      条数（1~100）
     * @param principal 已认证主体
     * @return 分页结果
     */
    public PageResult<DiagnosisItem> list(Long orderId, long current, long size, AuthPrincipal principal) {
        PageQuery page = PageQuery.of(current, size);
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        long total = diagnosisRevisionMapper.countByOrder(orderId);
        if (total == 0) {
            return PageResult.of(List.of(), 0L, current, size);
        }
        List<DiagnosisRevision> rows = diagnosisRevisionMapper.findPageAsc(orderId, page.offset(), (int) size);
        return PageResult.of(orderService.toDiagnosisItems(rows, order.currentDiagnosisRevisionId),
                total, current, size);
    }

    private String normalizePartsPlan(JsonNode root) {
        List<JsonNode> plan = JsonBody.arrayOrEmpty(root, "partsPlan");
        if (plan.isEmpty()) {
            return null;
        }
        if (plan.size() > MAX_PARTS_PLAN) {
            throw new BadRequestException("partsPlan 最多 " + MAX_PARTS_PLAN + " 行");
        }
        List<Map<String, Object>> entries = new ArrayList<>(plan.size());
        for (JsonNode element : plan) {
            JsonBody.rejectUnknown(element, PARTS_PLAN_ALLOWED, "partsPlan[]");
            Long partId = JsonBody.longOrNull(element, "partId");
            if (partId == null) {
                throw new BadRequestException("partsPlan[].partId 必填");
            }
            Part part = partMapper.findActiveById(partId);
            if (part == null || part.getStatus() == null || part.getStatus() != 1) {
                // 契约 §6 ⑤：partId 不存在或已停用 → 4103
                throw new BusinessException(ApiCode.PRECONDITION_FAILED, "partsPlan 中的配件不存在或已停用：" + partId);
            }
            Integer qty = JsonBody.intOrNull(element, "qty");
            if (qty != null && qty <= 0) {
                throw new BadRequestException("partsPlan[].qty 必须大于 0");
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("partId", partId);
            if (qty != null) {
                entry.put("qty", qty);
            }
            entries.add(entry);
        }
        entries.sort(Comparator.comparing(entry -> (Long) entry.get("partId")));
        return com.wxxm.common.JsonSupport.toJson(entries);
    }

    private static int parseResult(String raw) {
        if (raw == null) {
            throw new BadRequestException("result 必填");
        }
        String value = raw.trim();
        return switch (value) {
            case "REPAIRABLE", "1" -> 1;
            case "NFF", "2" -> 2;
            case "UNREPAIRABLE", "3" -> 3;
            default -> throw new BadRequestException("result 只能是 REPAIRABLE / NFF / UNREPAIRABLE");
        };
    }

    private static List<Long> readIds(JsonNode root, String field, int max) {
        List<JsonNode> nodes = JsonBody.arrayOrEmpty(root, field);
        if (nodes.size() > max) {
            throw new BadRequestException(field + " 最多 " + max + " 个");
        }
        List<Long> ids = new ArrayList<>(nodes.size());
        for (JsonNode node : nodes) {
            if (!node.isNumber() || !node.canConvertToExactIntegral()) {
                throw new BadRequestException(field + " 的元素必须是整数 id");
            }
            ids.add(node.asLong());
        }
        return ids;
    }

    /** 读库内当前 `repair_order.version`（0 行更新的错误信封要带它）。 */
    private int currentVersionOf(Long orderId) {
        RepairOrder now = repairOrderMapper.findById(orderId);
        return now == null || now.version == null ? 0 : now.version;
    }

    private static int safeVersion(RepairOrder order) {
        return order.version == null ? 0 : order.version;
    }
}
