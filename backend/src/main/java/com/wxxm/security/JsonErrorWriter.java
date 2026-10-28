package com.wxxm.security;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;

import java.io.IOException;

/**
 * 安全层 JSON 错误输出（401/403）。
 *
 * <p>刻意不依赖 ObjectMapper：报文结构固定、文案是常量，避免 Jackson 2/3 并存带来的耦合
 * （ADR-0020 已知限制第 1 条）。安全层失败必须是真实 HTTP 状态码，不得 200 + body.code 冒充。
 */
final class JsonErrorWriter {

    private JsonErrorWriter() {
    }

    static void write(HttpServletResponse response, int httpStatus, int code, String msg) throws IOException {
        response.setStatus(httpStatus);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"code\":" + code + ",\"msg\":\"" + escape(msg) + "\",\"data\":null}");
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
