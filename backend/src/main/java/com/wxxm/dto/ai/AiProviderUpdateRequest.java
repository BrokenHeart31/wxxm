package com.wxxm.dto.ai;

import java.util.List;

/**
 * AI Provider 配置写入请求（`ROUND-2` / 三）。
 *
 * <p><b>API Key 的处理约定</b>：
 * <ul>
 *   <li>字段缺省 / 空串 → 保持原 Key 不变（避免"改模型把 Key 冲掉"）；</li>
 *   <li>{@code __CLEAR__} → 清除已保存的 Key；</li>
 *   <li>其它值 → 覆盖为新 Key（服务端加密后落库）。</li>
 * </ul>
 *
 * <p>响应**永远不会**回显这个字段，因此前端只能"覆盖"或"清除"，无法"读取"。
 *
 * @param baseUrl          服务地址（必填）
 * @param model            默认模型（必填）
 * @param models           候选模型（可空）
 * @param structuredOutput 结构化输出档位（可空 = 保持原值）
 * @param apiKey           新密钥（约定见上）
 * @param enabled          是否启用
 * @param expectedVersion  乐观锁版本（可空 = 用库内当前值）
 */
public record AiProviderUpdateRequest(String baseUrl, String model, List<String> models,
                                      String structuredOutput, String apiKey, Boolean enabled,
                                      Integer expectedVersion) {
}
