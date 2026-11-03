package com.wxxm.unit;

import com.wxxm.config.TraceIdFilter;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 运行诊断的 traceId 行为（`T-P307`）。
 *
 * <p>钉住四件事，全部可稳定重复（不依赖"去日志里找一个随机值"）：
 * <ol>
 *   <li>请求期间 MDC 里有 traceId，且与响应头 {@code X-Trace-Id} 一致（能回查）；</li>
 *   <li>请求结束后 MDC 被清理 —— 否则线程池复用会把上一个请求的 ID 带到下一个请求；</li>
 *   <li>两次请求的 traceId 不同（不串线）；</li>
 *   <li>客户端传入的 {@code X-Trace-Id} **不被采信**（防日志注入与伪造关联）。</li>
 * </ol>
 *
 * <p>用 MockHttpServletRequest / FilterChain，不启动 Spring 上下文，毫秒级。
 */
class TraceIdFilterTest {

    private final TraceIdFilter filter = new TraceIdFilter();

    @Test
    @DisplayName("MDC 与响应头一致，且请求结束后被清理")
    void shouldPopulateMdcAndHeaderThenCleanUp() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> inMdc = new AtomicReference<>();
        FilterChain chain = (req, res) -> inMdc.set(MDC.get(TraceIdFilter.MDC_TRACE_ID));

        filter.doFilter(request, response, chain);

        String header = response.getHeader(TraceIdFilter.HEADER);
        assertThat(header).isNotBlank();
        assertThat(inMdc.get()).isEqualTo(header);
        // 关键：不能残留，否则线程池复用会串线
        assertThat(MDC.get(TraceIdFilter.MDC_TRACE_ID)).isNull();
    }

    @Test
    @DisplayName("两次请求的 traceId 不同")
    void shouldGenerateDifferentIdsPerRequest() throws Exception {
        MockHttpServletResponse r1 = new MockHttpServletResponse();
        MockHttpServletResponse r2 = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/a"), r1, (req, res) -> { });
        filter.doFilter(new MockHttpServletRequest("GET", "/b"), r2, (req, res) -> { });

        assertThat(r1.getHeader(TraceIdFilter.HEADER))
                .isNotBlank()
                .isNotEqualTo(r2.getHeader(TraceIdFilter.HEADER));
    }

    @Test
    @DisplayName("不采信客户端传入的 X-Trace-Id（防注入/伪造关联）")
    void shouldIgnoreClientSuppliedTraceId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders");
        request.addHeader(TraceIdFilter.HEADER, "client-forged-id");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> { });

        assertThat(response.getHeader(TraceIdFilter.HEADER))
                .isNotBlank()
                .isNotEqualTo("client-forged-id");
    }

    @Test
    @DisplayName("即使下游抛异常，MDC 也必须被清理")
    void shouldCleanUpMdcEvenWhenChainThrows() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        try {
            filter.doFilter(new MockHttpServletRequest("GET", "/boom"), response,
                    (FilterChain) (req, res) -> { throw new IllegalStateException("boom"); });
        } catch (Exception ignored) {
            // 预期：异常继续向上抛，但不能留下 MDC
        }
        assertThat(MDC.get(TraceIdFilter.MDC_TRACE_ID)).isNull();
    }
}
