package com.wxxm.service.assistant;

import com.wxxm.config.AssistantProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单用户请求频率限制（`T-P502` / `ADR-0074`）。
 *
 * <p><b>明确的边界</b>：进程内滑动窗口，**不是分布式限流**。单实例部署下有效；
 * 多实例时每个实例各限一份（总量 = 实例数 × 限额）。本轮不引入 Redis——
 * 项目没有 Redis，为了一个限额引中间件不划算，边界写在这里而不是藏着。
 *
 * <p>被限流时返回 429 + `Retry-After`（可重试），不是 503（服务没坏）。
 */
@Component
public class AssistantRateLimiter {

    /** 单用户最近一分钟的请求时间戳（毫秒）。 */
    private final Map<Long, Deque<Long>> windows = new ConcurrentHashMap<>();

    private final AssistantProperties.Limits limits;

    public AssistantRateLimiter(AssistantProperties properties) {
        this.limits = properties.getLimits();
    }

    /**
     * 尝试获取一次配额。
     *
     * @param userId 用户 id（null = 匿名，按 -1 计；正常链路已认证，不会为 null）
     * @return 结果（允许 / 拒绝 + 建议重试秒数）
     */
    public Result acquire(Long userId) {
        int limit = limits.getPerUserPerMinute();
        if (limit <= 0) {
            return new Result(true, 0, 0);
        }
        long now = System.currentTimeMillis();
        long windowStart = now - 60_000L;
        Deque<Long> window = windows.computeIfAbsent(userId == null ? -1L : userId,
                key -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < windowStart) {
                window.pollFirst();
            }
            if (window.size() >= limit) {
                Long oldest = window.peekFirst();
                long retryAfter = oldest == null ? 60L : Math.max(1L, (oldest + 60_000L - now + 999L) / 1000L);
                return new Result(false, retryAfter, window.size());
            }
            window.addLast(now);
            return new Result(true, 0, window.size());
        }
    }

    /** 测试与运维用：清空窗口（不影响业务语义）。 */
    public void reset() {
        windows.clear();
    }

    /**
     * 限流结果。
     *
     * @param allowed           是否允许
     * @param retryAfterSeconds 建议重试秒数（allowed=true 时为 0）
     * @param windowCount       当前窗口内已计请求数
     */
    public record Result(boolean allowed, long retryAfterSeconds, int windowCount) {
    }
}
