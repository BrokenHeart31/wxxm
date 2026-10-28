package com.wxxm.common.handler;

import com.wxxm.common.ApiCode;
import com.wxxm.common.R;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.IdempotencyInProgressException;
import com.wxxm.common.exception.KeyReusedException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.common.exception.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
        return ResponseEntity.ok(R.error(ex.getCode(), ex.getMessage(), ex.getData()));
    }

    /** 并发冲突：409。 */
    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<R<Object>> handleConflict(ConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(R.error(ex.getCode(), ex.getMessage(), null));
    }

    /** 同键不同请求体：422（不可重试）。 */
    @ExceptionHandler(KeyReusedException.class)
    public ResponseEntity<R<Object>> handleKeyReused(KeyReusedException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(R.error(ex.getCode(), ex.getMessage(), Map.of("reason", KeyReusedException.REASON)));
    }

    /** 同键首次仍在处理：409 + Retry-After（可退避重试）。 */
    @ExceptionHandler(IdempotencyInProgressException.class)
    public ResponseEntity<R<Object>> handleInProgress(IdempotencyInProgressException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(R.error(ex.getCode(), ex.getMessage(), Map.of("reason", IdempotencyInProgressException.REASON)));
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<R<Object>> handleBadRequest(BadRequestException ex) {
        return ResponseEntity.badRequest().body(R.error(ApiCode.BAD_REQUEST, ex.getMessage(), null));
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<R<Object>> handleNotFound(NotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(R.error(ApiCode.NOT_FOUND, ex.getMessage(), null));
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<R<Object>> handleUnauthorized(UnauthorizedException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(R.error(ApiCode.UNAUTHORIZED, ex.getMessage(), null));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<R<Object>> handleBeanValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            fields.putIfAbsent(fe.getField(), fe.getDefaultMessage());
        }
        return ResponseEntity.badRequest()
                .body(R.error(ApiCode.BAD_REQUEST, "参数校验失败", Map.of("fields", fields)));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<R<Object>> handleMethodValidation(HandlerMethodValidationException ex) {
        return ResponseEntity.badRequest().body(R.error(ApiCode.BAD_REQUEST, "参数校验失败", null));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class})
    public ResponseEntity<R<Object>> handleProtocol(Exception ex) {
        return ResponseEntity.badRequest().body(R.error(ApiCode.BAD_REQUEST, "请求格式或参数不合法", null));
    }

    /** 静态资源 / 未知路径：返回 JSON 404 而不是 HTML。 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<R<Object>> handleNoResource(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(R.error(ApiCode.NOT_FOUND, "资源不存在", null));
    }

    /** 方法级鉴权拒绝（@PreAuthorize）若逃出过滤器链，这里仍返回真实 403。 */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<R<Object>> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(R.error(ApiCode.FORBIDDEN, "无权限访问该资源", null));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<R<Object>> handleAuthentication(AuthenticationException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(R.error(ApiCode.UNAUTHORIZED, "未认证或登录已过期", null));
    }

    /** 兜底：500 + traceId，响应体不含堆栈 / SQL / 密钥（堆栈只进服务端日志）。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<R<Object>> handleUnexpected(Exception ex, HttpServletRequest request) {
        String traceId = MDC.get("traceId");
        log.error("unhandled exception traceId={} method={} uri={}", traceId, request.getMethod(),
                request.getRequestURI(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(R.error(ApiCode.INTERNAL_ERROR, "系统异常，请联系管理员并提供 traceId", Map.of("traceId",
                        traceId == null ? "-" : traceId)));
    }
}
