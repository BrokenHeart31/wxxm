package com.wxxm.unit;

import com.wxxm.common.ApiCode;
import com.wxxm.common.R;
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
}
