package com.wxxm.service.order;

import com.wxxm.common.ApiCode;
import com.wxxm.common.JsonSupport;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.IdempotencyInProgressException;
import com.wxxm.common.exception.KeyReusedException;
import com.wxxm.entity.IdempotencyRecord;
import com.wxxm.mapper.IdempotencyMapper;
import com.wxxm.service.IdempotencyService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * 幂等接线点（**不是 Servlet Filter**，`docs/design/11-p2-core-loop-arch.md` §5.3）。
 *
 * <p>为什么不做成 Filter：`scope` 由**路由固定**（`api-spec §5.2` 16 个），且必须与业务写入**共用同一个
 * 本地事务/连接**（`ADR-0040`、`api-spec §6.2`）。Filter 层拿不到路由固化的 `scope`，也无法共享事务，
 * 会造成"幂等行提交了、业务回滚了"的假占位。
 *
 * <p>协议（逐字对齐 §5.3）：
 * <ol>
 *   <li>取 `Idempotency-Key`（缺失 / 非法 → 400）；</li>
 *   <li>`scope` 由调用方按路由传入常量（未登记 → 抛 `IllegalStateException`，属代码缺陷不是客户端错）；</li>
 *   <li>`requestHash = SHA-256(method \n path \n 规范化 body)`（复用 {@link IdempotencyService}）；</li>
 *   <li>事务开头 `INSERT ... status=1 PROCESSING`；撞 `uk_idem_scope_key`（`1062`）→ 回读后按
 *       {@link IdempotencyService#decide} 分支；</li>
 *   <li>命中记录已过窗口（`expires_at < NOW(3)`）→ 删旧行后重新插入，视为全新请求；</li>
 *   <li>业务成功后**同事务** `UPDATE ... status=2` 并写 `response_code`/`response_body`/`resource_*`；</li>
 *   <li>业务抛异常 → 事务回滚 ⇒ 幂等行一并消失（`ADR-0040`「只落成功」由此自然成立）。</li>
 * </ol>
 *
 * <p>**并发语义（如实记录，别写成"并发必得 409"）**：同键同时到达时，第二个请求在唯一键上阻塞等待，
 * 首个提交后它读到 `status=2` 走 `REPLAY`。`IDEMPOTENCY_IN_PROGRESS`（409）只在"残留已提交的
 * `PROCESSING` 行（进程崩溃未收口）"时出现。
 */
@Component
public class OrderActionGuard {

    /** `POST /orders` 的幂等域（`api-spec §5.2`）。 */
    public static final String SCOPE_ORDER_CREATE = "order:create";
    /** `POST /orders/{id}/actions` 的幂等域。 */
    public static final String SCOPE_ORDER_ACTION = "order:action";
    /** `POST /orders/{id}/diagnoses` 的幂等域。 */
    public static final String SCOPE_ORDER_DIAGNOSIS = "order:diagnosis";
    /** `POST /orders/{id}/quotes` 的幂等域。 */
    public static final String SCOPE_QUOTE_CREATE = "quote:create";
    /** `POST .../quotes/{vid}/send` 的幂等域。 */
    public static final String SCOPE_QUOTE_SEND = "quote:send";
    /** `POST .../quotes/{vid}/reject` 的幂等域。 */
    public static final String SCOPE_QUOTE_REJECT = "quote:reject";
    /** `POST /orders/{id}/warranty-decisions` 的幂等域。 */
    public static final String SCOPE_WARRANTY_DECISION = "warranty:decision";
    /** `POST /orders/{id}/qc` 的幂等域（`endpoints-qc-report.md §1 ⑨`）。 */
    public static final String SCOPE_ORDER_QC = "order:qc";
    /** `POST /orders/{id}/reports` 的幂等域（`endpoints-qc-report.md §2 ⑨`）。 */
    public static final String SCOPE_REPORT_GENERATE = "report:generate";
    /** `POST /orders/{id}/reports/{vid}/issue` 的幂等域（`endpoints-qc-report.md §3 ⑨`）。 */
    public static final String SCOPE_REPORT_ISSUE = "report:issue";
    /** `POST /orders/{id}/parts/reservations` 的幂等域（`endpoints-quote-part §5 ⑨`）。 */
    public static final String SCOPE_PART_RESERVE = "part:reserve";
    /** `POST /orders/{id}/parts/consumptions` 的幂等域（`§6 ⑨`）。 */
    public static final String SCOPE_PART_CONSUME = "part:consume";
    /** `POST /orders/{id}/parts/returns` 的幂等域（`§7 ⑨`）。 */
    public static final String SCOPE_PART_RETURN = "part:return";
    /** `POST /orders/{id}/parts/releases` 的幂等域（`§12 ⑨`）。 */
    public static final String SCOPE_PART_RELEASE = "part:release";
    /** `POST /after-sales-cases` 的幂等域（`endpoints-qc-report.md §6 ⑨`，`T-P211`）。 */
    public static final String SCOPE_CASE_CREATE = "case:create";
    /** `POST /after-sales-cases/{id}/actions` 的幂等域（`endpoints-qc-report.md §7 ⑨`）。 */
    public static final String SCOPE_CASE_ACTION = "case:action";

    /** `Idempotency-Key`：长度 8~64，字符集 `[A-Za-z0-9_-]`（`api-spec §5.3`）。 */
    private static final Pattern KEY_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    private final IdempotencyMapper idempotencyMapper;
    private final IdempotencyService idempotencyService;

    public OrderActionGuard(IdempotencyMapper idempotencyMapper, IdempotencyService idempotencyService) {
        this.idempotencyMapper = idempotencyMapper;
        this.idempotencyService = idempotencyService;
    }

    /**
     * 幂等票据：`recordId` 用于后续收口；`replay=true` 时业务**不得执行**，直接返回 {@code replayData}。
     *
     * @param recordId   幂等记录 id（回放时也给出，便于排障；不得再更新）
     * @param replay     是否回放
     * @param replayData 回放的首次响应 `data`（已从 `response_body` 反序列化）
     */
    public record Ticket(Long recordId, boolean replay, Object replayData, Long resourceId) {
    }

    /**
     * 开启一次幂等请求（必须在业务事务内、业务写之前调用）。
     *
     * @param scope        路由固化的幂等域（必为上面 7 个常量之一）
     * @param idemKey      `Idempotency-Key` 头（可空 → 400）
     * @param method       HTTP 方法（`POST`）
     * @param path         去掉 query 的路径，含 context-path（如 `/api/orders/1001/actions`）
     * @param rawBody      原始请求体（`null` 按空串处理）
     * @param resourceType 资源类型（如 `repair_order`）
     * @return 票据
     * @throws BadRequestException             缺键 / 键格式不合法
     * @throws IdempotencyInProgressException  同键同体仍在处理（409 + `4202` + `Retry-After: 1`）
     * @throws KeyReusedException              同键异体（422 + `4202`）
     */
    public Ticket begin(String scope, String idemKey, String method, String path, String rawBody,
                        String resourceType) {
        if (scope == null || scope.isBlank()) {
            // scope 由路由常量固化；走到这里说明新端点忘了登记（代码缺陷，不是客户端错）
            throw new IllegalStateException("幂等 scope 未登记");
        }
        if (idemKey == null || idemKey.isBlank()) {
            throw new BadRequestException("缺少 Idempotency-Key 请求头");
        }
        if (!KEY_PATTERN.matcher(idemKey).matches()) {
            throw new BadRequestException("Idempotency-Key 必须为 8~64 位，且只含 [A-Za-z0-9_-]");
        }
        String requestHash = idempotencyService.requestHash(method, path, rawBody);

        IdempotencyRecord fresh = newRecord(scope, idemKey, requestHash, resourceType);
        try {
            idempotencyMapper.insertProcessing(fresh);
            return new Ticket(fresh.id, false, null, null);
        } catch (DataIntegrityViolationException duplicate) {
            // 同键已存在（或窗口已过）：回读后按 §5.4 分支处理，不把 1062 直接抛给用户
            return resolveExisting(scope, idemKey, requestHash, fresh);
        }
    }

    private Ticket resolveExisting(String scope, String idemKey, String requestHash, IdempotencyRecord fresh) {
        IdempotencyRecord existing = idempotencyMapper.findByScopeAndKey(scope, idemKey);
        if (existing == null) {
            // 记录刚被清理任务删掉：重试一次插入
            idempotencyMapper.insertProcessing(fresh);
            return new Ticket(fresh.id, false, null, null);
        }
        if (Boolean.TRUE.equals(existing.expired)) {
            // 去重窗口已过：删旧行后重新插入，视为全新请求（api-spec §5.4 第 4 行）
            idempotencyMapper.deleteById(existing.id);
            idempotencyMapper.insertProcessing(fresh);
            return new Ticket(fresh.id, false, null, null);
        }
        IdempotencyService.Decision decision =
                idempotencyService.decide(existing.requestHash, existing.status, requestHash);
        if (decision == IdempotencyService.Decision.REPLAY) {
            // 回放会把首次响应的业务数据交给调用方，因此必须先确认记录属于**当前主体**。
            // 只靠高熵 key 不够：同一浏览器/代理/日志泄露都可能让另一已认证用户拿到 key。
            String currentActor = AuditActor.current();
            if (existing.createdBy != null && !existing.createdBy.equals(currentActor)) {
                throw new ForbiddenException("该 Idempotency-Key 属于其他会话，不能回放");
            }
        }
        return switch (decision) {
            case REPLAY -> new Ticket(existing.id, true, JsonSupport.fromJson(existing.responseBody), existing.resourceId);
            case IN_PROGRESS -> throw new IdempotencyInProgressException("相同的请求正在处理中，请 1 秒后重试");
            case KEY_REUSED -> throw new KeyReusedException("Idempotency-Key 已用于不同的请求体，请换用新键");
            case NEW -> {
                idempotencyMapper.insertProcessing(fresh);
                yield new Ticket(fresh.id, false, null, null);
            }
        };
    }

    /**
     * 业务成功后**同事务**收口（`status=2` + 首次响应 + 资源指针）。
     *
     * @param ticket       幂等票据（回放票据会直接跳过）
     * @param data         本次响应的 `data`（会被序列化成 JSON 存入 `response_body` 供回放）
     * @param resourceType 资源类型
     * @param resourceId   资源 id
     */
    public void succeed(Ticket ticket, Object data, String resourceType, Long resourceId) {
        if (ticket == null || ticket.recordId() == null || ticket.replay()) {
            return;
        }
        // ck_idem_succeeded 要求 status=2 时 response_code 与 response_body 均非空 → 一次写全
        idempotencyMapper.markSucceeded(ticket.recordId(), ApiCode.OK, JsonSupport.toJson(data),
                resourceType, resourceId, AuditActor.current());
    }

    private static IdempotencyRecord newRecord(String scope, String idemKey, String requestHash,
                                              String resourceType) {
        IdempotencyRecord record = new IdempotencyRecord();
        record.scope = scope;
        record.idemKey = idemKey;
        record.requestHash = requestHash;
        record.resourceType = resourceType;
        record.createdBy = AuditActor.current();
        return record;
    }
}
