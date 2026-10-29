package com.wxxm.service.qc;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.RequestIds;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.entity.QcCheck;
import com.wxxm.entity.QcItem;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.AttachmentMapper;
import com.wxxm.mapper.QcCheckMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.service.order.OrderActionGuard;
import com.wxxm.vo.QcSubmittedVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 质检轮次提交（`T-P205`；契约 `docs/api/endpoints-qc-report.md §1`）。
 *
 * <p><b>三条不可协商的纪律（改代码前先读）</b>：
 * <ol>
 *   <li>**`result` 是派生值**：由 {@link QcResultDeriver} 从明细算出；客户端传 `result` → `400`
 *       （请求白名单里没有 `result`，`JsonBody.rejectUnknown` 会拦成参数错误）；</li>
 *   <li>**已提交轮次只读**：本类**只有 INSERT**，没有一行 `UPDATE qc_check` / `UPDATE qc_item`。
 *       第一次不合格的结论是事实，退回再修后再检是**新一轮新行**（`uk_qc_order_round` 保证不覆盖）；</li>
 *   <li>**必检项覆盖度是服务层校验**：`CHECK_CODES`（首版 4 项闭集，见 {@link CheckCodes}）
 *       没在数据库里，缺项 → `4103` + `data.missingCodes[]`（`AGENTS §7.2`：未录入=阻断，不静默通过）。</li>
 * </ol>
 *
 * <p>状态前置（`§1 ⑥`）：仅 `S50` 允许。`40` → `4101`（未完成维修）；`60+` → `4101`；`70`/`80` → `4102`。
 * 本端点是**非迁移入口**（不改 `repair_order`），故这些码走 `HTTP 200 + code`（`ADR-0052` 只收窄 `/actions`）。
 *
 * <p>`round_no` 并发：同事务内 `COALESCE(MAX(round_no),0)+1` → INSERT，撞 `uk_qc_order_round`
 * → 重算重试 1 次；仍冲突 → `409` + `4202` + `CONCURRENT_INSERT_CONFLICT`（`§1 ⑨`）。
 */
@Service
public class QcService {

    private static final Logger log = LoggerFactory.getLogger(QcService.class);

    /** 请求体允许字段（`result`/`roundNo`/`inspector`/`checkedAt`/`orderId` 一律不在其中 → 400）。 */
    private static final Set<String> ALLOWED = Set.of("items", "remark", "attachmentIds", "requestId");
    /** 单条明细允许字段（`result` 属于轮次，不属于明细；出现即 400）。 */
    private static final Set<String> ITEM_ALLOWED = Set.of(
            "checkCode", "checkName", "expected", "actual", "conclusion", "remark");

    /** 明细条数上限：闭集 4 项，留出余量但拒绝无界膨胀。 */
    private static final int MAX_ITEMS = 32;
    /** 附件上限（与建单一致）。 */
    private static final int MAX_ATTACHMENTS = 9;

    private final QcCheckMapper qcCheckMapper;
    private final AttachmentMapper attachmentMapper;
    private final OrderAccessGuard accessGuard;
    private final OrderActionGuard actionGuard;

    public QcService(QcCheckMapper qcCheckMapper,
                     AttachmentMapper attachmentMapper,
                     OrderAccessGuard accessGuard,
                     OrderActionGuard actionGuard) {
        this.qcCheckMapper = qcCheckMapper;
        this.attachmentMapper = attachmentMapper;
        this.accessGuard = accessGuard;
        this.actionGuard = actionGuard;
    }

    /**
     * 提交一个质检轮次（`POST /api/orders/{id}/qc`）。
     *
     * @param orderId   工单 id
     * @param rawBody   原始请求体（幂等 `request_hash` 基于原文）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体（`inspector` 取它，永不读请求体）
     * @return {@link QcSubmittedVO}，或幂等回放的首次响应
     */
    @Transactional
    public Object submit(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_ORDER_QC, idemKey,
                "POST", "/api/orders/" + orderId + "/qc", rawBody, "qc_check");
        if (ticket.replay()) {
            return ticket.replayData();
        }

        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        String roundRemark = JsonBody.optionalStr(root, "remark", 500);
        List<Long> attachmentIds = readAttachmentIds(root);

        // ② 资源存在 + 数据范围（越权是 403，不泄露工单存在性给客户主体）
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);

        // ⑥ 状态前置：只有 S50
        requireQcPending(order);

        // ④ 明细参数校验（去重 / 闭集 / FAIL 必带 remark / 覆盖度）
        List<ParsedItem> items = parseItems(root);
        requireCoverage(items);

        // result 派生（客户端不可传）
        List<Integer> conclusions = new ArrayList<>(items.size());
        for (ParsedItem item : items) {
            conclusions.add(item.conclusion());
        }
        int result = QcResultDeriver.derive(conclusions);

        String actor = AuditActor.current();
        String inspector = principal != null && principal.username() != null && !principal.username().isBlank()
                ? principal.username()
                : actor;

        QcCheck check = new QcCheck();
        check.orderId = orderId;
        check.roundNo = qcCheckMapper.nextRoundNo(orderId);
        check.result = result;
        check.inspector = inspector;
        // checkedAt 与 result 一次写全（ck_qc_checked：result<>0 时两列必须非空）
        check.checkedAt = LocalDateTime.now();
        check.remark = roundRemark;
        check.createdBy = actor;
        insertRoundWithRetry(check, orderId);

        List<QcSubmittedVO.FailedItem> failed = new ArrayList<>();
        List<QcSubmittedVO.PendingItem> pending = new ArrayList<>();
        for (ParsedItem parsed : items) {
            QcItem row = new QcItem();
            row.qcCheckId = check.id;
            row.checkCode = parsed.checkCode();
            row.checkName = parsed.checkName();
            row.expected = parsed.expected();
            row.actual = parsed.actual();
            row.conclusion = parsed.conclusion();
            row.remark = parsed.remark();
            row.createdBy = actor;
            qcCheckMapper.insertItem(row);
            if (parsed.conclusion() == QcResultDeriver.CONCLUSION_FAIL) {
                failed.add(new QcSubmittedVO.FailedItem(parsed.checkCode(), parsed.remark()));
            } else if (parsed.conclusion() == QcResultDeriver.CONCLUSION_PENDING) {
                pending.add(new QcSubmittedVO.PendingItem(parsed.checkCode()));
            }
        }

        bindAttachments(attachmentIds, check.id);

        log.info("qc round submitted orderId={} qcCheckId={} roundNo={} result={} failed={} pending={} requestId={}",
                orderId, check.id, check.roundNo, result, failed.size(), pending.size(), requestId);

        QcSubmittedVO response = new QcSubmittedVO(check.id, check.roundNo, result,
                QcResultDeriver.label(result), List.copyOf(failed), List.copyOf(pending));
        actionGuard.succeed(ticket, response, "qc_check", check.id);
        return response;
    }

    // ================================================================ 校验

    /**
     * 状态前置：`S50` 才允许提交质检轮次（`§1 ⑥`）。
     *
     * @param order 工单
     * @throws BusinessException `4102`（终态）/ `4101`（其它状态）
     */
    private static void requireQcPending(RepairOrder order) {
        OrderStatus current = OrderStatus.of(order.status);
        if (current.isTerminal()) {
            throw new BusinessException(ApiCode.TERMINAL_STATE, "订单已处于终态，不允许提交质检");
        }
        if (current == OrderStatus.REPAIRING) {
            throw new BusinessException(ApiCode.ILLEGAL_TRANSITION, "维修未完成（S40），不能提交质检");
        }
        if (current != OrderStatus.QC_PENDING) {
            throw new BusinessException(ApiCode.ILLEGAL_TRANSITION,
                    "只有 S50（待质检）才能提交质检轮次，当前状态：" + current.getLabel());
        }
    }

    /**
     * 解析并校验明细（`§1 ④` / `§1 ⑤` ①②）。
     *
     * @param root 请求体
     * @return 明细列表（保持请求顺序）
     */
    private List<ParsedItem> parseItems(JsonNode root) {
        List<JsonNode> raw = JsonBody.arrayOrEmpty(root, "items");
        if (raw.isEmpty()) {
            throw new BadRequestException("items 必填，至少 1 项");
        }
        if (raw.size() > MAX_ITEMS) {
            throw new BadRequestException("items 最多 " + MAX_ITEMS + " 项");
        }
        Set<String> seen = new LinkedHashSet<>();
        List<ParsedItem> items = new ArrayList<>(raw.size());
        for (JsonNode element : raw) {
            JsonBody.rejectUnknown(element, ITEM_ALLOWED, "items[]");
            String checkCode = JsonBody.requiredStr(element, "checkCode", 32);
            if (!CheckCodes.contains(checkCode)) {
                // 闭集外 → 参数错误（400），不是业务前置
                throw new BadRequestException("items[].checkCode 不在必检项闭集内：" + checkCode
                        + "（闭集：" + String.join(",", CheckCodes.ALL) + "）");
            }
            if (!seen.add(checkCode)) {
                // 对齐 uk_qci_check_code：先拦成 400，不让 1062 冒成 500
                throw new BadRequestException("items[].checkCode 在同一次请求内重复：" + checkCode);
            }
            String checkName = JsonBody.requiredStr(element, "checkName", 128);
            String expected = JsonBody.optionalStr(element, "expected", 255);
            String actual = JsonBody.optionalStr(element, "actual", 255);
            int conclusion = parseConclusion(JsonBody.str(element, "conclusion"));
            String remark = JsonBody.optionalStr(element, "remark", 500);
            if (conclusion == QcResultDeriver.CONCLUSION_FAIL && remark == null) {
                // 对齐 ck_qci_fail_remark：先拦成 400
                throw new BadRequestException("items[].conclusion=FAIL 时 remark 必填");
            }
            items.add(new ParsedItem(checkCode, checkName, expected, actual, conclusion, remark));
        }
        return items;
    }

    /**
     * 必检项覆盖度（`§1 ⑤③`）：请求的 `checkCode` 集合必须 ⊇ {@link CheckCodes#ALL}。
     *
     * @param items 已解析明细
     * @throws BusinessException `4103` + `data.missingCodes[]`
     */
    private static void requireCoverage(List<ParsedItem> items) {
        List<String> codes = new ArrayList<>(items.size());
        for (ParsedItem item : items) {
            codes.add(item.checkCode());
        }
        List<String> missing = CheckCodes.missingFrom(codes);
        if (!missing.isEmpty()) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("missingCodes", missing);
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "必检项未录全，缺少：" + String.join(",", missing), data);
        }
    }

    /** 结论闭集：接受 `PASS`/`FAIL`/`PENDING` 与 `1`/`2`/`3`（DB 存 TINYINT）。 */
    private static int parseConclusion(String raw) {
        if (raw == null) {
            throw new BadRequestException("items[].conclusion 必填");
        }
        return switch (raw.trim()) {
            case "PASS", "1" -> QcResultDeriver.CONCLUSION_PASS;
            case "FAIL", "2" -> QcResultDeriver.CONCLUSION_FAIL;
            case "PENDING", "3" -> QcResultDeriver.CONCLUSION_PENDING;
            default -> throw new BadRequestException("items[].conclusion 只能是 PASS / FAIL / PENDING");
        };
    }

    private static List<Long> readAttachmentIds(JsonNode root) {
        List<JsonNode> nodes = JsonBody.arrayOrEmpty(root, "attachmentIds");
        if (nodes.size() > MAX_ATTACHMENTS) {
            throw new BadRequestException("attachmentIds 最多 " + MAX_ATTACHMENTS + " 个");
        }
        List<Long> ids = new ArrayList<>(nodes.size());
        for (JsonNode node : nodes) {
            if (!node.isNumber() || !node.canConvertToExactIntegral()) {
                throw new BadRequestException("attachmentIds 的元素必须是整数 id");
            }
            ids.add(node.asLong());
        }
        return ids;
    }

    // ================================================================ 写入

    /**
     * INSERT 轮次头，撞 `uk_qc_order_round` 时重算 `round_no` **重试 1 次**（`§1 ⑨`）。
     *
     * @param check   轮次（`roundNo` 已填）
     * @param orderId 工单 id（重算轮次号用）
     * @throws ConcurrentInsertConflictException 重试后仍冲突 → `409` + `4202`
     */
    private void insertRoundWithRetry(QcCheck check, Long orderId) {
        try {
            qcCheckMapper.insert(check);
        } catch (DataIntegrityViolationException conflict) {
            check.roundNo = qcCheckMapper.nextRoundNo(orderId);
            try {
                qcCheckMapper.insert(check);
            } catch (DataIntegrityViolationException again) {
                throw new ConcurrentInsertConflictException("并发提交质检轮次冲突，请重新获取订单详情后重试");
            }
        }
    }

    /**
     * 绑定质检附件（`biz_type=2 AND biz_id=0 AND uploaded_by=本人 → qc_check.id`）。
     *
     * @param ids       附件 id 列表（可为空）
     * @param qcCheckId 本轮次 id
     * @throws ForbiddenException 行数不符（非本人 / 已归属其它轮次 / 不是质检类型）
     */
    private void bindAttachments(List<Long> ids, Long qcCheckId) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String uploader = AuditActor.current();
        int affected = attachmentMapper.bindQcAttachments(ids, qcCheckId, uploader, uploader);
        if (affected != ids.size()) {
            throw new ForbiddenException("附件不存在、不属于当前用户或已被其它质检轮次占用");
        }
    }

    /**
     * 一条已校验的明细（解析产物；避免在两层之间传递 {@code JsonNode}）。
     *
     * @param checkCode  闭集内检查项码
     * @param checkName  名称
     * @param expected   标准值（可空）
     * @param actual     实测值（可空）
     * @param conclusion 1 合格 / 2 不合格 / 3 待判定
     * @param remark     备注（`conclusion=2` 时必填）
     */
    private record ParsedItem(String checkCode, String checkName, String expected, String actual,
                              int conclusion, String remark) {
    }
}
