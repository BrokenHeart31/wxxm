package com.wxxm.vo.ai;

import java.util.List;

/**
 * AI Provider 配置视图（`ROUND-2` / 三；管理页用）。
 *
 * <p><b>永不包含密钥本体</b>：只有 {@link #keyHint}（掩码）与 {@link #configured}。
 * 页面能判断"有没有配、配的是哪一把"，但拿不到可用凭据。
 */
public class AiProviderView {

    public String code;
    /** `LOCAL` / `CLOUD`。 */
    public String kind;
    public String displayName;
    public String baseUrl;
    public String model;
    /** 候选模型（来自上次"刷新模型"或手工填写）。 */
    public List<String> models;
    /** 是否已启用（对用户开放切换）。 */
    public boolean enabled;
    /** 是否已具备调用条件（云端：Key 存在；本地：恒 true）。 */
    public boolean configured;
    /** 密钥掩码（如 `sk-a…3f9a`）；本地或未配置为 null。 */
    public String keyHint;
    /** `ONLINE` / `OFFLINE` / `UNCONFIGURED` / `DISABLED`。 */
    public String status;
    public String statusLabel;
    /** 状态说明（用户可读，不含内部地址与堆栈）。 */
    public String statusDetail;
    public Integer latencyMs;
    /** 乐观锁版本（保存时回传）。 */
    public int version;
    /** 是否需要重启才生效：本页恒 false（在线配置，写完即生效）。 */
    public boolean restartRequired;
    /** 结构化输出档位（仅云端有意义）。 */
    public String structuredOutput;
}
