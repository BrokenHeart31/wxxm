package com.wxxm.unit;

import com.wxxm.common.ApiCode;
import com.wxxm.common.R;
import com.wxxm.common.exception.AttachmentInfectedException;
import com.wxxm.common.exception.ScanProtocolException;
import com.wxxm.common.exception.ScanTimeoutException;
import com.wxxm.common.exception.ScanUnavailableException;
import com.wxxm.common.handler.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 上传相关异常的状态码映射（`T-P310` 审计发现）。
 *
 * <p>背景：文件名含 `NUL` 时 Tomcat 抛 `InvalidFileNameException`，Spring 包成
 * `MultipartException: Failed to parse multipart servlet request`。修复前它落到兜底 handler，
 * 对外表现为 **500 系统异常**——既误导客户端（以为服务端坏了，会重试），也污染告警。
 *
 * <p>本测试锁定两点：① 畸形 multipart → **400**；② 体积超限仍走**更具体**的 handler（400，且文案指 10MB）。
 * 二者都是"请求本身不合法"，与业务拒绝（200 + code）区分开。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("畸形 multipart（如文件名含 NUL）映射为 400，而不是 500")
    void shouldMapMalformedMultipartTo400() {
        ResponseEntity<R<Object>> response =
                handler.handleMalformedMultipart(new MultipartException("Failed to parse multipart servlet request"));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ApiCode.BAD_REQUEST);
        assertThat(response.getBody().msg()).contains("上传请求格式不合法");
    }

    @Test
    @DisplayName("Spring 的异常分派确实选到子类 handler（不是靠注释推理）")
    void shouldResolveMostSpecificHandler() {
        // 直接调用 handler 方法无法证明"运行时会不会被别的 handler 抢走"；
        // 这里用 Spring 自己的解析器验证分派结果（与实际请求走的是同一套算法）。
        ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);

        assertThat(resolver.resolveMethod(new MaxUploadSizeExceededException(1024L)).getName())
                .as("MaxUploadSizeExceededException 必须落到体积超限 handler")
                .isEqualTo("handleUploadTooLarge");
        assertThat(resolver.resolveMethod(new MultipartException("bad boundary")).getName())
                .as("普通 MultipartException 必须落到畸形请求 handler")
                .isEqualTo("handleMalformedMultipart");
    }

    @Test
    @DisplayName("体积超限仍由更具体的 handler 处理：400 且点名 10MB")
    void shouldKeepUploadTooLargeAs400WithLimit() {
        ResponseEntity<R<Object>> response =
                handler.handleUploadTooLarge(new MaxUploadSizeExceededException(10L * 1024 * 1024));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().msg()).contains("10MB");
    }

    // ---------------------------------------------------------------- 扫描拒绝（T-P316）

    @Test
    @DisplayName("恶意文件：422 + 4501，且响应体不含签名名")
    void shouldMapInfectedTo422() {
        ResponseEntity<R<Object>> response =
                handler.handleAttachmentInfected(new AttachmentInfectedException("Win.Test.EICAR_HDB-1"));

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ApiCode.ATTACHMENT_INFECTED);
        assertThat(data(response)).containsEntry("reason", "ATTACHMENT_INFECTED")
                .containsEntry("scanStatus", "INFECTED")
                .containsEntry("retryable", false);
        // 签名名属于检测能力情报，不出网
        assertThat(response.getBody().msg()).doesNotContain("EICAR");
        assertThat(String.valueOf(response.getBody().data())).doesNotContain("EICAR");
    }

    @Test
    @DisplayName("扫描服务不可用：503 + 4502")
    void shouldMapScanUnavailableTo503() {
        ResponseEntity<R<Object>> response = handler.handleScanUnavailable(new ScanUnavailableException());

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ApiCode.SCAN_UNAVAILABLE);
        assertThat(data(response)).containsEntry("retryable", true);
        assertThat(response.getHeaders().getFirst("Retry-After")).isNull();
    }

    @Test
    @DisplayName("扫描超时：503 + 4503 + Retry-After: 1（唯一明确可重试的一种）")
    void shouldMapScanTimeoutTo503WithRetryAfter() {
        ResponseEntity<R<Object>> response = handler.handleScanTimeout(new ScanTimeoutException());

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ApiCode.SCAN_TIMEOUT);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("1");
        assertThat(data(response)).containsEntry("retryable", true);
    }

    @Test
    @DisplayName("扫描协议异常：503 + 4504，绝不回退放行")
    void shouldMapScanProtocolTo503() {
        ResponseEntity<R<Object>> response = handler.handleScanProtocol(new ScanProtocolException());

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ApiCode.SCAN_PROTOCOL_ERROR);
        assertThat(data(response)).containsEntry("retryable", false);
    }

    @Test
    @DisplayName("四种扫描拒绝各有专属 handler（不会被业务异常 200 分支抢走）")
    void shouldResolveDedicatedScanHandlers() {
        ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);

        assertThat(resolver.resolveMethod(new AttachmentInfectedException("x")).getName())
                .isEqualTo("handleAttachmentInfected");
        assertThat(resolver.resolveMethod(new ScanUnavailableException()).getName())
                .isEqualTo("handleScanUnavailable");
        assertThat(resolver.resolveMethod(new ScanTimeoutException()).getName())
                .isEqualTo("handleScanTimeout");
        assertThat(resolver.resolveMethod(new ScanProtocolException()).getName())
                .isEqualTo("handleScanProtocol");
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, Object> data(ResponseEntity<R<Object>> response) {
        return (java.util.Map<String, Object>) response.getBody().data();
    }
}
