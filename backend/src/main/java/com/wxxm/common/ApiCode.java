package com.wxxm.common;

/**
 * 业务码常量（契约唯一权威：docs/api/api-spec.md 第 3.2 节）。
 *
 * <p>纪律（ADR-0044，由 ADR-0052 收窄）：4xx 只表达协议 / 身份 / **迁移入口上的非法状态迁移** / 并发；
 * 其余业务规则拒绝一律 HTTP 200 + code != 0。
 * 本类不新增任何码——新增业务码必须先改契约。
 */
public final class ApiCode {

    /** 成功。 */
    public static final int OK = 0;
    /** 协议 / 参数错误（HTTP 400）。 */
    public static final int BAD_REQUEST = 400;
    /** 未认证 / 令牌失效 / 口令错（HTTP 401）。 */
    public static final int UNAUTHORIZED = 401;
    /** 已认证但无权限 / 数据范围越权（HTTP 403）。 */
    public static final int FORBIDDEN = 403;
    /** 资源不存在（HTTP 404，返回 JSON）。 */
    public static final int NOT_FOUND = 404;
    /** 未捕获异常（HTTP 500，不返回堆栈）。 */
    public static final int INTERNAL_ERROR = 500;

    /** 非法状态迁移（HTTP 400，`ADR-0052`；仅在 `/actions` 迁移入口上，其它入口保持 200）。 */
    public static final int ILLEGAL_TRANSITION = 4101;
    /** 终态 / 不可变对象被写（HTTP 400，`ADR-0052`；`/actions` 上为 400，报告/`PATCH` 等非迁移路径仍 200）。 */
    public static final int TERMINAL_STATE = 4102;
    /** 业务前置不满足（HTTP 200）。 */
    public static final int PRECONDITION_FAILED = 4103;
    /** NFF 专用前置不满足（HTTP 200）。 */
    public static final int NFF_PRECONDITION = 4104;
    /** 报价失效或不可确认（HTTP 200）。 */
    public static final int QUOTE_INVALID = 4105;
    /** 并发版本冲突（HTTP 409）。 */
    public static final int VERSION_CONFLICT = 4106;
    /** 需要审批而审批缺失 / 未通过（HTTP 200）。 */
    public static final int APPROVAL_REQUIRED = 4107;
    /** 需要二次确认（HTTP 200）。 */
    public static final int SECOND_CONFIRM_REQUIRED = 4108;
    /** 库存不足（HTTP 200）。 */
    public static final int STOCK_INSUFFICIENT = 4201;
    /** 重复操作（HTTP 409/422，具体看 data.reason）。 */
    public static final int DUPLICATE_OPERATION = 4202;
    /** 附件未通过安全扫描（检出恶意内容，HTTP 422，`ADR-0069`）。 */
    public static final int ATTACHMENT_INFECTED = 4501;
    /** 安全扫描服务不可用（HTTP 503，`ADR-0069`）。 */
    public static final int SCAN_UNAVAILABLE = 4502;
    /** 安全扫描超时（HTTP 503 + Retry-After，`ADR-0069`）。 */
    public static final int SCAN_TIMEOUT = 4503;
    /** 安全扫描协议异常 / 结论不可信（HTTP 503，`ADR-0069`）。 */
    public static final int SCAN_PROTOCOL_ERROR = 4504;
    /** 退款金额超限（HTTP 200）。 */
    public static final int REFUND_EXCEEDS = 4401;
    /** 售后事件状态不允许（HTTP 200）。 */
    public static final int AFTER_SALES_STATE = 4402;
    /** 知识文档重复（同内容 + 同版本已存在，HTTP 409，`ADR-0070`）。 */
    public static final int KNOWLEDGE_DUPLICATE = 4601;
    /** 知识文档解析失败 / 无可提取内容（HTTP 200 + 文档状态=失败，`ADR-0070`）。 */
    public static final int KNOWLEDGE_PARSE_FAILED = 4602;
    /** 知识索引不可用（embedding 服务不可用 / 维度不符，HTTP 200 + 文档状态=失败）。 */
    public static final int KNOWLEDGE_INDEX_FAILED = 4603;
    /** 知识文档状态不允许该操作（如对已停用文档重建索引，HTTP 409）。 */
    public static final int KNOWLEDGE_STATE_CONFLICT = 4604;
    /** 生成模型不可用（连不上 / 5xx / 未安装，HTTP 503，`ADR-0073`）。 */
    public static final int ASSISTANT_MODEL_UNAVAILABLE = 4701;
    /** 生成模型超时（HTTP 503 + Retry-After，`ADR-0073`）。 */
    public static final int ASSISTANT_MODEL_TIMEOUT = 4702;
    /** 云端助手未配置 / 未授权 / 不满足外发条件（HTTP 503，`ADR-0074`）。 */
    public static final int ASSISTANT_CLOUD_UNAVAILABLE = 4703;
    /** 云端预算超限（HTTP 200，`ADR-0074`；CLOUD_ONLY 下拒绝生成，AUTO 下回退本地）。 */
    public static final int ASSISTANT_BUDGET_EXCEEDED = 4704;
    /** 助手请求频率超限（HTTP 429 + Retry-After，`ADR-0074`）。 */
    public static final int ASSISTANT_RATE_LIMITED = 4705;
    /** 流式生成被中断（客户端断开 / 写流失败，HTTP 503，`ADR-0075`）。 */
    public static final int ASSISTANT_STREAM_ABORTED = 4706;

    private ApiCode() {
    }
}
