package com.wxxm.vo.ai;

import java.util.List;

/**
 * 助手窗口的模型切换视图（`ROUND-2` / 三 / 3.1）。
 *
 * <p>只下发"选哪个、能不能用、现在是什么状态"三类信息：
 * **不含 baseUrl、不含 keyHint、不含任何密钥片段**——普通技师不需要知道服务地址，
 * 知道了也只是扩大攻击面。管理页用 {@link AiProviderView}，两者刻意分开。
 *
 * @param options     可选 Provider（本地 + 云端，按 kind 排序）
 * @param defaultCode 新会话默认选中的 Provider（云端已配置则优先云端）
 */
public record AiModelSwitchVO(List<ModelOption> options, String defaultCode) {

    /**
     * 一个可切换的模型来源。
     *
     * @param code        稳定标识（`ollama` / `deepseek`）
     * @param label       界面名（如「本地模型 · Ollama」）
     * @param kind        `LOCAL` / `CLOUD`
     * @param model       当前实际使用的模型名（未配置时为 null）
     * @param models      可选模型
     * @param selectable  是否可切换（未配置 / 已停用 / 离线时为 false）
     * @param status      `ONLINE` / `OFFLINE` / `UNCONFIGURED` / `DISABLED`
     * @param statusLabel 状态中文（如「在线」「未配置」）
     * @param detail      一句话原因（连不上时说清是超时还是拒绝连接，不说内部地址）
     * @param cloud       是否会把数据发到本机之外（前端据此显示"云端服务"提示）
     */
    public record ModelOption(String code, String label, String kind, String model, List<String> models,
                              boolean selectable, String status, String statusLabel, String detail,
                              boolean cloud) {
    }
}
