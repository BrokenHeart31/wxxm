package com.wxxm.vo.ai;

import java.util.List;

/**
 * 连接测试结果（`ROUND-2` / 三 / 3.2）。
 *
 * @param ok        是否连通
 * @param status    `ONLINE` / `OFFLINE` / `UNCONFIGURED` / `DISABLED`
 * @param message   用户可读结论（成功："连接正常，可用模型 N 个"；失败：具体原因）
 * @param models    本次探测到的模型（成功时）
 * @param latencyMs 往返耗时（毫秒）
 */
public record AiTestResultVO(boolean ok, String status, String message, List<String> models, Integer latencyMs) {
}
