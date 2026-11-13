package com.wxxm.common.handler;

import com.wxxm.common.ApiCode;
import com.wxxm.common.R;
import com.wxxm.common.exception.ActiveOrderExistsException;
import com.wxxm.common.exception.AssistantBudgetExceededException;
import com.wxxm.common.exception.AssistantCloudUnavailableException;
import com.wxxm.common.exception.AssistantModelTimeoutException;
import com.wxxm.common.exception.AssistantModelUnavailableException;
import com.wxxm.common.exception.AssistantRateLimitedException;
import com.wxxm.common.exception.AssistantStreamAbortedException;
import com.wxxm.common.exception.AttachmentInfectedException;
import com.wxxm.common.exception.AttachmentScanRejectionException;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BizKeyConflictException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.IdempotencyInProgressException;
import com.wxxm.common.exception.IllegalTransitionException;
import com.wxxm.common.exception.KeyReusedException;
import com.wxxm.common.exception.KnowledgeConflictException;
import com.wxxm.common.exception.KnowledgeIndexUnavailableException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.common.exception.ScanProtocolException;
import com.wxxm.common.exception.ScanTimeoutException;
import com.wxxm.common.exception.ScanUnavailableException;
import com.wxxm.common.exception.TerminalStateException;
import com.wxxm.common.exception.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一异常出口（单一出口，ADR-0047 第 1 条）。
 *
 * <p>映射纪律（ADR-0044 / api-spec 第 3 节）：
 * <ul>
 *   <li>业务规则拒绝 -> HTTP 200 + code != 0</li>
 *   <li>参数 / 协议 -> 400；未认证 -> 401；无权限 -> 403；不存在 -> 404</li>
 *   <li>并发冲突 -> 409 + 4106；幂等键重用 -> 422 + 4202 + data.reason</li>
 *   <li>未知异常 -> 500 + traceId，**不返回堆栈 / SQL / 密钥**</li>
 * </ul>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 业务规则拒绝：HTTP 200 + code（ADR-0044 两层语义的核心一条）。 */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<R<Object>> handleBusiness(BusinessException ex) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(R.error(ex.getCode(), ex.getMessage(), ex.getData()));
    }

    /**
     * 附件被安全扫描判定为恶意（`4501`）→ **HTTP 422**（`T-P316` / `ADR-0069`）。
     *
     * <p>为什么是 422 而非 400：请求本身合法，是**内容**不可接受；为什么不是 200 + code：
     * 这是"上传没有发生"，客户端必须能凭状态码知道"库里没有这条附件"，而不是去列表里找。
     */
    @ExceptionHandler(AttachmentInfectedException.class)
    public ResponseEntity<R<Object>> handleAttachmentInfected(AttachmentInfectedException ex) {
        log.warn("attachment rejected: scan status=INFECTED reason={}", ex.getReason());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), scanPayload(ex)));
    }

    /**
     * 扫描服务不可用（`4502`）→ **HTTP 503**（`T-P316` / `ADR-0069`）。
     *
     * <p>503 的语义是"服务依赖暂时不可用"，与"你的文件有问题"彻底分开；
     * 不返回任何拓扑/协议细节，诊断信息只进服务端日志。
     */
    @ExceptionHandler(ScanUnavailableException.class)
    public ResponseEntity<R<Object>> handleScanUnavailable(ScanUnavailableException ex) {
        log.warn("attachment rejected: scan status=UNAVAILABLE reason={}", ex.getReason());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), scanPayload(ex)));
    }

    /**
     * 扫描超时（`4503`）→ **HTTP 503 + `Retry-After: 1`**（`T-P316` / `ADR-0069`）。
     *
     * <p>四种扫描失败里只有它带 `Retry-After`：超时是"这一次没来得及"，原样重发通常能过。
     */
    @ExceptionHandler(ScanTimeoutException.class)
    public ResponseEntity<R<Object>> handleScanTimeout(ScanTimeoutException ex) {
        log.warn("attachment rejected: scan status=TIMEOUT reason={}", ex.getReason());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(R.error(ex.getCode(), ex.getMessage(), scanPayload(ex)));
    }

    /**
     * 扫描结论不可信（`4504`）→ **HTTP 503**（`T-P316` / `ADR-0069`）。
     *
     * <p>**绝不能回退放行**：这里落到 `catch` 的分支如果返回"通过"，等于把扫描器的 bug
     * 变成上传通道的后门。状态码用 503 而不是 422：用户没法通过换文件解决。
     */
    @ExceptionHandler(ScanProtocolException.class)
    public ResponseEntity<R<Object>> handleScanProtocol(ScanProtocolException ex) {
        log.warn("attachment rejected: scan status=ERROR reason={}", ex.getReason());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), scanPayload(ex)));
    }

    /** 扫描拒绝的统一 `data`：机器可判别的原因 + 是否可重试（不含签名名、不含协议原文）。 */
    private static Map<String, Object> scanPayload(AttachmentScanRejectionException ex) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", ex.getReason());
        data.put("scanStatus", ex.getScanStatus());
        data.put("retryable", ex.isRetryable());
        return data;
    }

    /**
     * 非法状态迁移（`/actions` 上的 `4101`）：**全仓唯一**把 `41xx` 映射成 HTTP 400 的地方之一。
     *
     * <p>`ADR-0052`：`(action, 当前 status)` 无匹配边 = 这个动作在当前状态**永远**不合法（改请求也没用），
     * 属请求构造/流程错误，用真实 400。`data` 必须含 `currentStatus` 与 `allowedActions[]`，前端据此重渲染按钮。
     * **禁止**把该 400 扩大到"业务异常一律 4xx"（`4103/4104/4105/4107/4108/4201` 仍是 200）。
     */
    @ExceptionHandler(IllegalTransitionException.class)
    public ResponseEntity<R<Object>> handleIllegalTransition(IllegalTransitionException ex) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(R.error(ex.getCode(), ex.getMessage(), ex.getData()));
    }

    /**
     * 终态被写（`/actions` 上的 `4102`）：同样映射成**真实 HTTP 400**（`ADR-0052`）。
     *
     * <p>`data.terminal=true` 且 `allowedActions=[]`；非迁移路径（报告不可变、`PATCH` 终态）不走本 handler。
     */
    @ExceptionHandler(TerminalStateException.class)
    public ResponseEntity<R<Object>> handleTerminalState(TerminalStateException ex) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(R.error(ex.getCode(), ex.getMessage(), ex.getData()));
    }

    /**
     * 悲观锁失败（MySQL 1213 死锁 / 1205 锁等待超时）：**409 + 4202**，不落 500。
     *
     * <p>本轮 QA 发现 reserve/consume 的加锁顺序相反可形成死锁；虽然已统一为
     * 「先 part_usage 后 part_stock」，但生产仍可能遇到与外部事务的锁环。契约把并发冲突
     * 归为可重试（409/4202 + CONCURRENT_INSERT_CONFLICT），因此在这里兜底，
     * 而不是让客户端看到一个无法区分的 500。复用既有业务码，不新增码。
     */
    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ResponseEntity<R<Object>> handlePessimisticLock(PessimisticLockingFailureException ex) {
        log.warn("pessimistic lock failure mapped to 409: {}", ex.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ApiCode.DUPLICATE_OPERATION, "并发冲突，请重试",
                        Map.of("reason", ConcurrentInsertConflictException.REASON)));
    }

    /** 并发冲突：409。 */
    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<R<Object>> handleConflict(ConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), ex.getData()));
    }

    /**
     * 同一设备已有未结束工单：**409** + `4202` + `data.reason=ACTIVE_ORDER_EXISTS`（`ADR-0090`）。
     *
     * <p>与 4106（版本过期）刻意分开：4106 的处置是"刷新后重试"，这里的处置是
     * "去处理那张已存在的单"——把两者混成同一个码，前端只能给出错误的下一步。
     */
    @ExceptionHandler(ActiveOrderExistsException.class)
    public ResponseEntity<R<Object>> handleActiveOrder(ActiveOrderExistsException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), ex.getData()));
    }

    /**
     * 并发插入撞业务唯一键：**409** + `4202` + `data.reason=CONCURRENT_INSERT_CONFLICT`（可重试：先重读再决定）。
     */
    @ExceptionHandler(ConcurrentInsertConflictException.class)
    public ResponseEntity<R<Object>> handleConcurrentInsert(ConcurrentInsertConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), ex.getData()));
    }

    /** 同键不同请求体：422（不可重试）。 */
    @ExceptionHandler(KeyReusedException.class)
    public ResponseEntity<R<Object>> handleKeyReused(KeyReusedException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), Map.of("reason", KeyReusedException.REASON)));
    }

    /**
     * 业务唯一键已用于不同参数（如 `uk_pst_biz_key` 同 `requestId` 不同数量/原因）：**422** + `4202`
     * + `data.reason=BIZ_KEY_CONFLICT`（`api-spec §3.2`）。
     *
     * <p>与 {@link KeyReusedException} 同为 422，但 `reason` 不同：前者是 `Idempotency-Key` 被复用到
     * 不同请求体，后者是数据库业务键被复用到不同业务参数。**两者都不可重试**，靠 `reason` 区分。
     */
    @ExceptionHandler(BizKeyConflictException.class)
    public ResponseEntity<R<Object>> handleBizKeyConflict(BizKeyConflictException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), Map.of("reason", BizKeyConflictException.REASON)));
    }

    /**
     * 知识库状态冲突（`4601`/`4604`）→ **HTTP 409**（`ADR-0070`）。
     *
     * <p>`4601` 的 `data` 带 `existingDocumentId`，前端可直接跳转到已存在文档；
     * `4604` 说明当前状态不允许该操作（例如对已停用文档重建索引）。
     */
    @ExceptionHandler(KnowledgeConflictException.class)
    public ResponseEntity<R<Object>> handleKnowledgeConflict(KnowledgeConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), ex.getData()));
    }

    /**
     * 检索依赖不可用（`4603`）→ **HTTP 503**（`ADR-0070`）。
     *
     * <p>与"没有搜到"区分：这里检索**没有执行**，客户端应重试或提示"知识服务暂不可用"。
     */
    @ExceptionHandler(KnowledgeIndexUnavailableException.class)
    public ResponseEntity<R<Object>> handleKnowledgeUnavailable(KnowledgeIndexUnavailableException ex) {
        log.warn("knowledge retrieval unavailable: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), "知识检索服务暂不可用，请稍后重试", null));
    }

    /**
     * 生成模型不可用（`4701`）→ **HTTP 503**（`ADR-0073`）。
     *
     * <p>与"证据不足/没有相关资料"严格区分：那些是 `200 + answerType`，是诚实回答；
     * 这里是**生成服务本身不可用**，绝不能返回一个看起来成功的空回答。
     */
    @ExceptionHandler(AssistantModelUnavailableException.class)
    public ResponseEntity<R<Object>> handleAssistantModelUnavailable(AssistantModelUnavailableException ex) {
        log.warn("assistant model unavailable: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), "智能助手生成服务暂不可用，请稍后重试", null));
    }

    /**
     * 生成超时（`4702`）→ **HTTP 503 + `Retry-After: 1`（`ADR-0073`）。
     *
     * <p>本地 CPU 生成 30~90s 是常态，偶发超时原样重发通常能过（与 `4503` 同型）。
     */
    @ExceptionHandler(AssistantModelTimeoutException.class)
    public ResponseEntity<R<Object>> handleAssistantModelTimeout(AssistantModelTimeoutException ex) {
        log.warn("assistant model timeout: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(R.error(ex.getCode(), "智能助手生成超时，请稍后重试", null));
    }

    /**
     * 云端助手不可用 / 未授权（`4703`）→ **HTTP 503**（`ADR-0074`）。
     *
     * <p>**不回落本地**：CLOUD_ONLY 的语义是"只走经授权的云端"；静默换成别家模型
     * 会让用户以为数据按云端策略处理。原因写进服务端日志，响应只给可读结论。
     */
    @ExceptionHandler(AssistantCloudUnavailableException.class)
    public ResponseEntity<R<Object>> handleAssistantCloudUnavailable(AssistantCloudUnavailableException ex) {
        log.warn("assistant cloud unavailable: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), ex.getMessage(), null));
    }

    /**
     * 流式生成被中断（`4706`）→ **HTTP 503**（`ADR-0075`）。
     *
     * <p>中断时已经发出的增量**不是完成品**；这里明确返回失败，不写助手消息。
     */
    @ExceptionHandler(AssistantStreamAbortedException.class)
    public ResponseEntity<R<Object>> handleAssistantStreamAborted(AssistantStreamAbortedException ex) {
        log.warn("assistant stream aborted: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ex.getCode(), "生成过程中断，请重试", null));
    }

    /**
     * 频率超限（`4705`）→ **HTTP 429 + `Retry-After`**（`ADR-0074`）。
     *
     * <p>与 503 的区别：服务是好的，只是发得太快；`Retry-After` 让客户端知道等多久。
     */
    @ExceptionHandler(AssistantRateLimitedException.class)
    public ResponseEntity<R<Object>> handleAssistantRateLimited(AssistantRateLimitedException ex) {
        log.warn("assistant rate limited: retryAfter={}s", ex.getRetryAfterSeconds());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(R.error(ex.getCode(), "助手请求过于频繁，请稍后重试", null));
    }

    /**
     * 云端预算超限（`4704`）→ **HTTP 200 + code**（`ADR-0074`）。
     *
     * <p>预算不足是业务规则拒绝，不是服务故障：客户端应提示管理员调预算或改用本地模型，
     * 而不是无脑重试。`data.budgetReason` 给出机器可判别的原因。
     */
    @ExceptionHandler(AssistantBudgetExceededException.class)
    public ResponseEntity<R<Object>> handleAssistantBudget(AssistantBudgetExceededException ex) {
        log.warn("assistant budget exceeded: reason={}", ex.getBudgetReason());
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("budgetReason", ex.getBudgetReason());
        data.put("retryable", false);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(R.error(ex.getCode(), ex.getMessage(), data));
    }

    /** 同键首次仍在处理：409 + Retry-After（可退避重试）。 */
    @ExceptionHandler(IdempotencyInProgressException.class)
    public ResponseEntity<R<Object>> handleInProgress(IdempotencyInProgressException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(R.error(ex.getCode(), ex.getMessage(), Map.of("reason", IdempotencyInProgressException.REASON)));
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<R<Object>> handleBadRequest(BadRequestException ex) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(R.error(ApiCode.BAD_REQUEST, ex.getMessage(), ex.getData()));
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<R<Object>> handleNotFound(NotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON).body(R.error(ApiCode.NOT_FOUND, ex.getMessage(), null));
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<R<Object>> handleUnauthorized(UnauthorizedException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ApiCode.UNAUTHORIZED, ex.getMessage(), null));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<R<Object>> handleBeanValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            fields.putIfAbsent(fe.getField(), fe.getDefaultMessage());
        }
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ApiCode.BAD_REQUEST, "参数校验失败", Map.of("fields", fields)));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<R<Object>> handleMethodValidation(HandlerMethodValidationException ex) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(R.error(ApiCode.BAD_REQUEST, "参数校验失败", null));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class})
    public ResponseEntity<R<Object>> handleProtocol(Exception ex) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(R.error(ApiCode.BAD_REQUEST, "请求格式或参数不合法", null));
    }

    /**
     * 畸形 multipart（`T-P310` 审计发现）：**客户端输入问题**，不是系统故障。
     *
     * <p>典型触发：文件名含 `NUL`（`a\0b.png`）→ Tomcat 的 `InvalidFileNameException`
     * → Spring 包成 `MultipartException: Failed to parse multipart servlet request`。
     * 修复前该异常落到兜底 handler，返回 **500 + traceId**（对外是"系统异常"，对内是噪音告警）；
     * 修复后为 **400**，与"超 10MB""类型不符"一致，都属于"这个请求本身不合法"。
     *
     * <p>**为什么不在服务层消毒**：请求在进入 Controller 之前就被容器拒绝，
     * `FileSignature#sanitizeFileName` 根本没机会执行；能在这一层做的是**给出正确的状态码**。
     *
     * <p>`MaxUploadSizeExceededException` 是本类的子类，由更具体的 handler 处理，不会走到这里。
     */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<R<Object>> handleMalformedMultipart(MultipartException ex) {
        log.warn("malformed multipart request rejected as 400: {}", ex.getMessage());
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ApiCode.BAD_REQUEST, "上传请求格式不合法（文件名或分段异常）", null));
    }

    /**
     * 上传体积超限（`T-P310`）：容器在进入 Controller 前就抛，服务层拿不到文件。
     *
     * <p>**必须是 400 不是 500**：契约 §9 ⑪ 把"超 10MB"定义为 `400`。
     * 这里不读 `ex.getMaxUploadSize()`（容器单位与契约口径不同，回给客户端只会造成歧义），
     * 统一文案指向契约常量 10MB。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<R<Object>> handleUploadTooLarge(MaxUploadSizeExceededException ex) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(R.error(ApiCode.BAD_REQUEST, "文件超过 10MB 上限", null));
    }

    /** 静态资源 / 未知路径：返回 JSON 404 而不是 HTML。 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<R<Object>> handleNoResource(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON).body(R.error(ApiCode.NOT_FOUND, "资源不存在", null));
    }

    /** 方法级鉴权拒绝（@PreAuthorize）若逃出过滤器链，这里仍返回真实 403。 */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<R<Object>> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON).body(R.error(ApiCode.FORBIDDEN, "无权限访问该资源", null));
    }

    /**
     * 数据范围越权（{@code DataScope.resolveBranch} 抛出）：同样走**真实 403**，与 {@link AccessDeniedException} 同出口口径。
     *
     * <p>刻意与 200 + code≠0 的业务拒绝分开：越权是 4xx，客户端与网关必须能凭状态码拦截（AGENTS 6.2）。
     */
    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<R<Object>> handleForbidden(ForbiddenException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON).body(R.error(ApiCode.FORBIDDEN, ex.getMessage(), null));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<R<Object>> handleAuthentication(AuthenticationException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ApiCode.UNAUTHORIZED, "未认证或登录已过期", null));
    }

    /** 兜底：500 + traceId，响应体不含堆栈 / SQL / 密钥（堆栈只进服务端日志）。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<R<Object>> handleUnexpected(Exception ex, HttpServletRequest request) {
        String traceId = MDC.get("traceId");
        log.error("unhandled exception traceId={} method={} uri={}", traceId, request.getMethod(),
                request.getRequestURI(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).contentType(MediaType.APPLICATION_JSON)
                .body(R.error(ApiCode.INTERNAL_ERROR, "系统异常，请联系管理员并提供 traceId", Map.of("traceId",
                        traceId == null ? "-" : traceId)));
    }
}
