package com.wxxm.service.report;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonBody;
import com.wxxm.common.JsonSupport;
import com.wxxm.common.RequestIds;
import com.wxxm.common.TimeFormats;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.dto.RepairOrderUpdate;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.QuoteVersion;
import com.wxxm.entity.RepairOrder;
import com.wxxm.entity.ReportVersion;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.QcCheckMapper;
import com.wxxm.mapper.QuoteVersionMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.mapper.ReportVersionMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.service.order.OrderActionGuard;
import com.wxxm.service.order.OrderNoGenerator;
import com.wxxm.vo.QcRoundRow;
import com.wxxm.vo.ReportContentVO;
import com.wxxm.vo.ReportDetailVO;
import com.wxxm.vo.ReportGeneratedVO;
import com.wxxm.vo.ReportIssuedVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 报告版本：生成草稿 / 签发 / 读取 / 渲染（`T-P212`；契约 `docs/api/endpoints-qc-report.md §2`~`§5`）。
 *
 * <p><b>四条不变量（本类存在的理由）</b>：
 * <ol>
 *   <li>**快照是写时复制**：生成时实时聚合 → 规范化 JSON → `content_hash` → 落库。
 *       之后**任何**读路径（`GET /reports/{id}`、`GET /reports/{id}/content`）只读 `snapshot_json`，
 *       **不再聚合**——这就是"签发后修改业务数据不回溯报告"（`R-I4`）；</li>
 *   <li>**签发即冻结**：`1 → 2` 用条件 UPDATE（`WHERE id=? AND status=1`），0 行 → `4102`。
 *       已签发版本的内容列由 DB 触发器强制不可改；本类另在写路径把 `SQLException` 翻成可读
 *       `4102`，**不靠吃异常**；</li>
 *   <li>**同一订单最多 1 个草稿**（服务层约束，DDL 无此唯一键）：已存在 `status=1` → **原地重建同版本号**，
 *       否则 INSERT `version_no+1`，且 `supersedes_version_id` 指向旧版（旧版保持 `2 已签发` 不被改写）；</li>
 *   <li>**三列追溯必须落**：`diagnosis_revision_id` / `quote_version_id`（NFF 单 NULL）/ `qc_check_id`（NFF 单 NULL）。
 *       一律按服务端当前指针与"最新一轮通过"读取，**客户端提供即为伪造**（请求白名单里没有这三个键）。</li>
 * </ol>
 *
 * <p>`report_no` 走 `branch` 单一计数器（前缀 `WG`），与 `WX`/`SH` 共用同一个 `seq_value`（`C-13`）：
 * 每出一版都是新号，**不回收作废版本的号**。先发号后落库，若 INSERT 撞唯唯一键并改走"原地重建"，
 * 会留下号段空洞——这是为保证"快照里必须有报告号"（`R-I2`）而接受的取舍，不影响唯一性与可追溯性。
 *
 * <p>**交付草稿的容错差异（有意为之）**：`DELIVER` 的同事务草稿（{@link #createDeliveryDraft}）
 * **不套用** `§2 ⑤` 的完整前置（诊断/报价/质检必须齐备）——那些前置属于"显式生成报告"端点，
 * 若在交付副作用里也强制，会造出"已收钱却因为少一张质检单而无法交付"的死锁。交付草稿缺什么就省略
 * 哪个块（`09 §1.7` 第 4 条），**绝不伪造数据、也绝不返回假成功**。
 */
@Service
public class ReportService {

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    /** 生成请求允许字段（`templateCode` 为只读字段：接受但忽略其值）。 */
    private static final Set<String> GENERATE_ALLOWED = Set.of("requestId", "expectedVersion", "templateCode");
    /** 签发请求**空体**：任何字段都拒（签发不改内容）。 */
    private static final Set<String> ISSUE_ALLOWED = Set.of();

    private final ReportVersionMapper reportVersionMapper;
    private final RepairOrderMapper repairOrderMapper;
    private final DiagnosisRevisionMapper diagnosisRevisionMapper;
    private final QuoteVersionMapper quoteVersionMapper;
    private final QcCheckMapper qcCheckMapper;
    private final OrderNoGenerator orderNoGenerator;
    private final OrderAccessGuard accessGuard;
    private final OrderActionGuard actionGuard;
    private final ReportSnapshotBuilder snapshotBuilder;

    public ReportService(ReportVersionMapper reportVersionMapper,
                         RepairOrderMapper repairOrderMapper,
                         DiagnosisRevisionMapper diagnosisRevisionMapper,
                         QuoteVersionMapper quoteVersionMapper,
                         QcCheckMapper qcCheckMapper,
                         OrderNoGenerator orderNoGenerator,
                         OrderAccessGuard accessGuard,
                         OrderActionGuard actionGuard,
                         ReportSnapshotBuilder snapshotBuilder) {
        this.reportVersionMapper = reportVersionMapper;
        this.repairOrderMapper = repairOrderMapper;
        this.diagnosisRevisionMapper = diagnosisRevisionMapper;
        this.quoteVersionMapper = quoteVersionMapper;
        this.qcCheckMapper = qcCheckMapper;
        this.orderNoGenerator = orderNoGenerator;
        this.accessGuard = accessGuard;
        this.actionGuard = actionGuard;
        this.snapshotBuilder = snapshotBuilder;
    }

    // ================================================================ 生成草稿

    /**
     * 生成报告草稿（`POST /api/orders/{id}/reports`）。
     *
     * @param orderId   工单 id
     * @param rawBody   原始请求体（`{requestId, expectedVersion, templateCode?}`）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     * @return {@link ReportGeneratedVO}，或幂等回放的首次响应
     */
    @Transactional
    public Object generate(Long orderId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_REPORT_GENERATE, idemKey,
                "POST", "/api/orders/" + orderId + "/reports", rawBody, "report_version");
        if (ticket.replay()) {
            return ticket.replayData();
        }

        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, GENERATE_ALLOWED, "请求体");
        String requestId = RequestIds.require(JsonBody.str(root, "requestId"));
        Integer expectedVersion = JsonBody.intOrNull(root, "expectedVersion");
        if (expectedVersion == null) {
            throw new BadRequestException("expectedVersion 必填（本端点会更新 current_report_version_id）");
        }
        // templateCode 是只读字段：允许出现但**不读它的值**（服务端按 repair_order.nff 决定）

        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        requireGeneratable(order);

        int currentVersion = order.version == null ? 0 : order.version;
        if (expectedVersion != currentVersion) {
            throw ConflictException.staleVersion(currentVersion);
        }

        // 追溯三列（NFF 单无报价无质检）
        boolean nff = ReportTemplates.isNff(order.nff);
        Long diagnosisId = resolveDiagnosisId(order);
        Long quoteVersionId = nff ? null : resolveConfirmedQuoteId(order);
        Long qcCheckId = nff ? null : resolvePassedQcId(order);

        String actor = AuditActor.current();
        LocalDateTime generatedAt = LocalDateTime.now();
        String templateCode = ReportTemplates.codeOf(order.nff);

        ReportVersion draft = reportVersionMapper.findDraft(orderId);
        ReportVersion target;
        boolean overwrite;
        if (draft != null) {
            // 原地重建同版本号（触发器允许 DRAFT 改内容）
            target = draft;
            overwrite = true;
        } else {
            target = new ReportVersion();
            target.orderId = orderId;
            target.versionNo = reportVersionMapper.nextVersionNo(orderId);
            target.reportNo = orderNoGenerator.nextReportNo(branchIdOf(order), actor);
            ReportVersion latest = reportVersionMapper.findLatest(orderId);
            target.supersedesVersionId = latest == null ? null : latest.id;
            target.status = 1;
            overwrite = false;
        }
        target.templateCode = templateCode;
        target.templateVersion = ReportTemplates.VERSION;
        target.diagnosisRevisionId = diagnosisId;
        target.quoteVersionId = quoteVersionId;
        target.qcCheckId = qcCheckId;
        target.generatedBy = actor;
        target.generatedAt = generatedAt;
        target.createdBy = actor;
        target.updatedBy = actor;

        ReportSnapshotBuilder.Context ctx = new ReportSnapshotBuilder.Context(target.reportNo, target.versionNo,
                templateCode, ReportTemplates.VERSION, order, diagnosisId, quoteVersionId, qcCheckId,
                deliveryInputOf(order), actor, generatedAt);
        ReportSnapshotCanonicalizer.Snapshot snapshot = ReportSnapshotCanonicalizer.of(snapshotBuilder.build(ctx));
        target.snapshotJson = snapshot.json();
        target.contentHash = snapshot.hash();

        Long reportId = overwrite ? rewriteDraft(target) : insertWithRetry(target, orderId);

        // 指针回写（条件 UPDATE；0 行 → 409/4106）
        RepairOrderUpdate update = new RepairOrderUpdate();
        update.id = orderId;
        update.expectedVersion = expectedVersion;
        update.actor = actor;
        update.setReportPointer = reportId;
        if (repairOrderMapper.applyUpdate(update) != 1) {
            throw ConflictException.staleVersion(currentVersionOf(orderId));
        }

        log.info("report draft generated orderId={} reportId={} versionNo={} templateCode={} contentHash={} requestId={}",
                orderId, reportId, target.versionNo, templateCode, snapshot.hash(), requestId);

        ReportGeneratedVO response = new ReportGeneratedVO(reportId, target.reportNo, target.versionNo,
                "DRAFT", templateCode, snapshot.hash(),
                new ReportGeneratedVO.Traces(diagnosisId, quoteVersionId, qcCheckId));
        actionGuard.succeed(ticket, response, "report_version", reportId);
        return response;
    }

    /**
     * 原地重建草稿（`WHERE id=? AND status=1`）；0 行 = 已不是草稿 → `4102`。
     *
     * @param version 版本（含新内容列）
     * @return 报告 id
     */
    private Long rewriteDraft(ReportVersion version) {
        int affected;
        try {
            affected = reportVersionMapper.updateDraft(version);
        } catch (DataIntegrityViolationException ex) {
            // 触发器 trg_report_version_bu 的 "IMMUTABLE: report content is frozen once issued"
            throw immutableReport();
        }
        if (affected != 1) {
            throw immutableReport();
        }
        return version.id;
    }

    /**
     * INSERT 新版本，撞 `uk_rv_order_ver` / `uk_rv_report_no` 时重试 1 次（`§2 ⑨`）。
     *
     * @param version 版本
     * @param orderId 工单 id
     * @return 新报告 id
     */
    private Long insertWithRetry(ReportVersion version, Long orderId) {
        try {
            reportVersionMapper.insert(version);
            return version.id;
        } catch (DataIntegrityViolationException conflict) {
            // 并发两次生成：另一事务已插入同 version_no → 本次改走"原地重建"分支
            ReportVersion draft = reportVersionMapper.findDraft(orderId);
            if (draft != null) {
                version.id = draft.id;
                version.reportNo = draft.reportNo;
                version.versionNo = draft.versionNo;
                version.supersedesVersionId = draft.supersedesVersionId;
                return rewriteDraft(version);
            }
            version.versionNo = reportVersionMapper.nextVersionNo(orderId);
            try {
                reportVersionMapper.insert(version);
                return version.id;
            } catch (DataIntegrityViolationException again) {
                throw new ConcurrentInsertConflictException("并发生成报告冲突，请重新获取订单详情后重试");
            }
        }
    }

    // ================================================================ 签发

    /**
     * 签发报告（`POST /api/orders/{id}/reports/{vid}/issue`）：`1 DRAFT → 2 ISSUED`。
     *
     * @param orderId   工单 id
     * @param reportId  报告版本 id
     * @param rawBody   原始请求体（**必须为空体**）
     * @param idemKey   `Idempotency-Key`（必填）
     * @param principal 已认证主体
     * @return {@link ReportIssuedVO}，或幂等回放的首次响应
     */
    @Transactional
    public Object issue(Long orderId, Long reportId, String rawBody, String idemKey, AuthPrincipal principal) {
        OrderActionGuard.Ticket ticket = actionGuard.begin(OrderActionGuard.SCOPE_REPORT_ISSUE, idemKey,
                "POST", "/api/orders/" + orderId + "/reports/" + reportId + "/issue", rawBody, "report_version");
        if (ticket.replay()) {
            return ticket.replayData();
        }
        JsonNode root = JsonBody.object(rawBody);
        JsonBody.rejectUnknown(root, ISSUE_ALLOWED, "请求体（签发为空体，不接受任何快照/内容字段）");

        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);
        requireIssuable(order);

        ReportVersion report = reportId == null ? null : reportVersionMapper.findById(reportId);
        if (report == null || !orderId.equals(report.orderId)) {
            throw new NotFoundException("报告版本不存在或不属于该工单");
        }
        // 快照篡改检测：库里 content_hash 必须可由 snapshot_json 复算
        verifySnapshot(report);
        if (report.status == null || report.status != 1) {
            throw new BusinessException(ApiCode.TERMINAL_STATE,
                    "报告不是草稿状态，不能签发（已签发/已作废的报告内容不可变）");
        }
        String actor = AuditActor.current();
        int affected;
        try {
            affected = reportVersionMapper.issueOneShot(reportId, actor);
        } catch (DataIntegrityViolationException ex) {
            throw immutableReport();
        }
        if (affected != 1) {
            // 并发两次签发：第二次 0 行 → 4102（不是 500）
            throw new BusinessException(ApiCode.TERMINAL_STATE, "报告已被其它操作签发或作废，请重新获取");
        }
        ReportVersion issued = reportVersionMapper.findById(reportId);
        log.info("report issued orderId={} reportId={} reportNo={} issuedBy={}", orderId, reportId,
                issued == null ? report.reportNo : issued.reportNo, actor);
        ReportIssuedVO response = new ReportIssuedVO(reportId,
                issued == null ? report.reportNo : issued.reportNo, "ISSUED", actor,
                TimeFormats.iso(issued == null ? null : issued.issuedAt),
                issued == null ? report.contentHash : issued.contentHash);
        actionGuard.succeed(ticket, response, "report_version", reportId);
        return response;
    }

    // ================================================================ 读取

    /**
     * 报告元数据 + 快照（`GET /api/reports/{id}`）：**只从 `snapshot_json` 读**。
     *
     * @param reportId  报告版本 id
     * @param principal 已认证主体（客户只可见自己已签发的报告）
     * @return 详情
     */
    public ReportDetailVO detail(Long reportId, AuthPrincipal principal) {
        ReportVersion report = requireVisibleReport(reportId, principal);
        verifySnapshot(report);
        JsonNode snapshot = JsonSupport.readTree(report.snapshotJson);
        return new ReportDetailVO(report.id, report.reportNo, report.orderId,
                report.versionNo == null ? 0 : report.versionNo,
                report.status == null ? 0 : report.status,
                ReportHtmlRenderer.statusLabel(report.status == null ? 0 : report.status),
                report.templateCode, report.templateVersion, report.contentHash,
                new ReportGeneratedVO.Traces(report.diagnosisRevisionId, report.quoteVersionId, report.qcCheckId),
                report.supersedesVersionId, report.generatedBy, TimeFormats.iso(report.generatedAt),
                report.issuedBy, TimeFormats.iso(report.issuedAt), report.voidReason, snapshot);
    }

    /**
     * 报告正文（`GET /api/reports/{id}/content`）：**渲染前重算 `content_hash`，不一致不渲染**（`§5 ⑤`）。
     *
     * @param reportId  报告版本 id
     * @param principal 已认证主体（客户读草稿 → `404`）
     * @return HTML + 文件名 + 状态（控制器据此设响应头）
     */
    public ReportContentVO content(Long reportId, AuthPrincipal principal) {
        ReportVersion report = requireVisibleReport(reportId, principal);
        verifySnapshot(report);
        JsonNode snapshot = JsonSupport.readTree(report.snapshotJson);
        int status = report.status == null ? 0 : report.status;
        String html = ReportHtmlRenderer.render(snapshot, report.reportNo, status);
        return new ReportContentVO(html, report.reportNo + ".html", status, ReportHtmlRenderer.statusLabel(status));
    }

    // ================================================================ 交付草稿（T-P206 副作用）

    /**
     * `DELIVER` 的同事务报告草稿（`api-spec §9 B6 ⑥`、`endpoints-order.md §10 ⑥`）。
     *
     * <p>行为：
     * <ul>
     *   <li>本单已有未签发草稿 → **复用不新建**（返回其 id，不重建内容）；</li>
     *   <li>否则 INSERT 一版 `status=1` 草稿；`template_code` 按 `repair_order.nff` 决定；</li>
     *   <li>追溯三列：诊断 = 当前生效版；报价 / 质检 = NFF 单为 NULL，否则取当前已确认报价与最新通过轮次
     *       （**缺失就不写**，不伪造）。</li>
     * </ul>
     *
     * <p>交付信息由调用方传入（此刻 `repair_order.delivered_*` 还没 UPDATE，读库会读到空值）。
     * **本方法不回写 `repair_order.current_report_version_id`**：调用方（`OrderActionService#deliver`）
     * 把指针放进它自己那条条件 UPDATE，保证 `version` 只递增一次（`C-08`）。
     *
     * @param order    工单（交付前状态）
     * @param delivery 即将落库的交付信息
     * @param actor    操作者
     * @return 报告版本 id（复用或新建）
     */
    public Long createDeliveryDraft(RepairOrder order, ReportSnapshotBuilder.DeliveryInput delivery, String actor) {
        ReportVersion existingDraft = reportVersionMapper.findDraft(order.id);
        if (existingDraft != null) {
            return existingDraft.id;
        }
        boolean nff = ReportTemplates.isNff(order.nff);
        Long diagnosisId = order.currentDiagnosisRevisionId;
        Long quoteVersionId = null;
        Long qcCheckId = null;
        if (!nff) {
            quoteVersionId = resolveConfirmedQuoteIdQuietly(order);
            QcRoundRow passed = qcCheckMapper.findLatestPassed(order.id);
            qcCheckId = passed == null ? null : passed.id;
        }
        String templateCode = ReportTemplates.codeOf(order.nff);
        LocalDateTime generatedAt = LocalDateTime.now();

        ReportVersion version = new ReportVersion();
        version.orderId = order.id;
        version.versionNo = reportVersionMapper.nextVersionNo(order.id);
        version.reportNo = orderNoGenerator.nextReportNo(branchIdOf(order), actor);
        version.status = 1;
        version.templateCode = templateCode;
        version.templateVersion = ReportTemplates.VERSION;
        version.diagnosisRevisionId = diagnosisId;
        version.quoteVersionId = quoteVersionId;
        version.qcCheckId = qcCheckId;
        ReportVersion latest = reportVersionMapper.findLatest(order.id);
        version.supersedesVersionId = latest == null ? null : latest.id;
        version.generatedBy = actor;
        version.generatedAt = generatedAt;
        version.createdBy = actor;
        version.updatedBy = actor;

        ReportSnapshotBuilder.Context ctx = new ReportSnapshotBuilder.Context(version.reportNo, version.versionNo,
                templateCode, ReportTemplates.VERSION, order, diagnosisId, quoteVersionId, qcCheckId,
                delivery == null ? ReportSnapshotBuilder.DeliveryInput.empty() : delivery, actor, generatedAt);
        ReportSnapshotCanonicalizer.Snapshot snapshot = ReportSnapshotCanonicalizer.of(snapshotBuilder.build(ctx));
        version.snapshotJson = snapshot.json();
        version.contentHash = snapshot.hash();

        reportVersionMapper.insert(version);
        log.info("delivery report draft created orderId={} reportId={} versionNo={} templateCode={}",
                order.id, version.id, version.versionNo, templateCode);
        return version.id;
    }

    // ================================================================ 内部

    /**
     * 生成前的状态前置（`§2 ⑥`）：`status ∈ {60,70}`；`50` 及以前 → `4101`；`80` → `4102`。
     *
     * @param order 工单
     */
    private static void requireGeneratable(RepairOrder order) {
        OrderStatus status = OrderStatus.of(order.status);
        if (status.isTerminal()) {
            throw new BusinessException(ApiCode.TERMINAL_STATE, "订单已处于终态，不能生成报告");
        }
        if (status != OrderStatus.READY && status != OrderStatus.DELIVERED) {
            throw new BusinessException(ApiCode.ILLEGAL_TRANSITION,
                    "只有 S60/S70 才能生成报告，当前状态：" + status.getLabel());
        }
    }

    /**
     * 签发前的状态前置（`§3 ⑥`）：订单 `status ∈ {60,70}`。
     *
     * @param order 工单
     */
    private static void requireIssuable(RepairOrder order) {
        OrderStatus status = OrderStatus.of(order.status);
        if (status.isTerminal()) {
            throw new BusinessException(ApiCode.TERMINAL_STATE, "订单已处于终态，不能签发报告");
        }
        if (status != OrderStatus.READY && status != OrderStatus.DELIVERED) {
            throw new BusinessException(ApiCode.ILLEGAL_TRANSITION,
                    "只有 S60/S70 才能签发报告，当前状态：" + status.getLabel());
        }
    }

    /**
     * 诊断版本 id（`§2 ⑤`）：必须有当前生效诊断，否则 `4103`。
     *
     * @param order 工单
     * @return 诊断版本 id
     */
    private Long resolveDiagnosisId(RepairOrder order) {
        if (order.currentDiagnosisRevisionId == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "缺少当前生效诊断版本，不能生成报告");
        }
        DiagnosisRevision revision = diagnosisRevisionMapper.findById(order.currentDiagnosisRevisionId);
        if (revision == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "当前生效诊断版本不存在，不能生成报告");
        }
        return revision.id;
    }

    /**
     * 已确认报价版本 id（`§2 ⑤`）：当前指针必须指向 `status=3 CONFIRMED`，否则 `4103`。
     *
     * @param order 工单
     * @return 报价版本 id
     */
    private Long resolveConfirmedQuoteId(RepairOrder order) {
        QuoteVersion confirmed = order.currentQuoteVersionId == null
                ? quoteVersionMapper.findLatestConfirmed(order.id)
                : quoteVersionMapper.findById(order.currentQuoteVersionId);
        if (confirmed == null || confirmed.status == null || confirmed.status != 3) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "没有已确认的报价版本，不能生成报告");
        }
        return confirmed.id;
    }

    /**
     * 已确认报价 id（**不抛异常**版本，供交付草稿使用：交付不能因报价状态被卡死）。
     *
     * @param order 工单
     * @return 版本 id；没有已确认报价返回 null
     */
    private Long resolveConfirmedQuoteIdQuietly(RepairOrder order) {
        QuoteVersion confirmed = order.currentQuoteVersionId == null
                ? quoteVersionMapper.findLatestConfirmed(order.id)
                : quoteVersionMapper.findById(order.currentQuoteVersionId);
        return confirmed != null && confirmed.status != null && confirmed.status == 3 ? confirmed.id : null;
    }

    /**
     * 质检轮次 id（`§2 ⑤`）：必须存在且 `result=1`，否则 `4103`。
     *
     * @param order 工单
     * @return 轮次 id
     */
    private Long resolvePassedQcId(RepairOrder order) {
        QcRoundRow passed = qcCheckMapper.findLatestPassed(order.id);
        if (passed == null) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "没有通过的质检轮次，不能生成报告");
        }
        return passed.id;
    }

    /**
     * 读库内已有的交付信息（未交付时全空）。
     *
     * @param order 工单
     * @return 交付输入
     */
    private static ReportSnapshotBuilder.DeliveryInput deliveryInputOf(RepairOrder order) {
        return new ReportSnapshotBuilder.DeliveryInput(order.deliveredAt, order.receiverName, order.paidAmount,
                order.warrantyMonths, order.warrantyEndAt);
    }

    /**
     * 取报告并做可见性判定（`§4 ③` / `§5 ③`）。
     *
     * <p>客户主体：报告所属订单的客户必须 = 令牌主体，且报告 `status=2`（**草稿对客户 `404`**，
     * 不泄露存在性）。员工：`report:read` 由 `@PreAuthorize` 保证，这里再按数据范围收敛网点。
     *
     * @param reportId  报告 id
     * @param principal 主体
     * @return 报告
     */
    private ReportVersion requireVisibleReport(Long reportId, AuthPrincipal principal) {
        ReportVersion report = reportId == null ? null : reportVersionMapper.findById(reportId);
        if (report == null) {
            throw new NotFoundException("报告不存在");
        }
        RepairOrder order = repairOrderMapper.findById(report.orderId);
        if (order == null || principal == null) {
            throw new NotFoundException("报告不存在");
        }
        if (!principal.isStaff()) {
            if (!principal.id().equals(order.customerId) || report.status == null || report.status != 2) {
                // 客户读他人报告 / 读草稿 → 404（不泄露存在性）
                throw new NotFoundException("报告不存在");
            }
            return report;
        }
        accessGuard.requireRead(order, principal);
        return report;
    }

    /**
     * 快照防篡改校验（`§4 ⑤` / `§5 ⑤` / `§3 ⑤`）：重算哈希与库内 `content_hash` 比对。
     *
     * @param report 报告
     * @throws BusinessException `4102` + `data.expectedHash/actualHash`（不一致即"被篡改，不得出网/签发"）
     */
    private static void verifySnapshot(ReportVersion report) {
        String actual = ReportSnapshotCanonicalizer.hashOf(report.snapshotJson);
        if (!actual.equals(report.contentHash)) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("expectedHash", report.contentHash);
            data.put("actualHash", actual);
            throw new BusinessException(ApiCode.TERMINAL_STATE,
                    "报告快照哈希不一致，内容可能已被篡改，拒绝签发/出网", data);
        }
    }

    /**
     * 「报告已冻结」的可读错误（`4102`）：替代直接抛 `SQLException`。
     *
     * @return 业务异常
     */
    private static BusinessException immutableReport() {
        return new BusinessException(ApiCode.TERMINAL_STATE,
                "报告已签发/已作废，内容列不可修改（只允许新版本，version_no+1）");
    }

    /** 网点 id（`branch_id` 为空时退化为 1，与建单口径一致）。 */
    private static long branchIdOf(RepairOrder order) {
        return order.branchId == null ? 1L : order.branchId;
    }

    /** 读库内当前 `repair_order.version`（0 行更新的错误信封要带它）。 */
    private int currentVersionOf(Long orderId) {
        RepairOrder now = repairOrderMapper.findById(orderId);
        return now == null || now.version == null ? 0 : now.version;
    }
}
