package com.wxxm.common.exception;

/**
 * 附件安全扫描拒绝的**公共基类**（`T-P316` / `ADR-0069`）。
 *
 * <p>四个子类对应四种"非 CLEAN"的收场，HTTP 状态不同、可重试性不同：
 * <table border="1">
 *   <caption>扫描拒绝的四种收场</caption>
 *   <tr><th>子类</th><th>code</th><th>HTTP</th><th>可重试</th><th>触发</th></tr>
 *   <tr><td>{@link AttachmentInfectedException}</td><td>4501</td><td>422</td><td>否</td>
 *       <td>引擎明确检出恶意内容</td></tr>
 *   <tr><td>{@link ScanUnavailableException}</td><td>4502</td><td>503</td><td>稍后</td>
 *       <td>服务未启动 / 连不上 / 病毒库未就绪</td></tr>
 *   <tr><td>{@link ScanTimeoutException}</td><td>4503</td><td>503 + Retry-After</td><td>是</td>
 *       <td>扫描超过时限</td></tr>
 *   <tr><td>{@link ScanProtocolException}</td><td>4504</td><td>503</td><td>否（需排障）</td>
 *       <td>空响应 / 无法解析 / 结论不可信</td></tr>
 * </table>
 *
 * <p><b>为什么 422 而不是 400</b>：请求的语法、大小、类型全都合法，是**内容**不可接受；
 * `400` 会把"文件有问题"和"请求写错了"混在一起，客户端无法区分要不要提示用户换文件。
 *
 * <p><b>为什么几种服务故障都归 503 而不是塞进 4xx</b>：4xx 表示"你的请求有问题"，
 * 而这里是"我们的依赖有问题"——把它记成 4xx 会让前端提示用户"文件格式不对"，
 * 用户反复换文件也没用。
 */
public abstract class AttachmentScanRejectionException extends ApiException {

    private final String reason;
    private final String scanStatus;
    private final boolean retryable;

    protected AttachmentScanRejectionException(int code, String message, String reason,
                                               String scanStatus, boolean retryable) {
        super(code, message);
        this.reason = reason;
        this.scanStatus = scanStatus;
        this.retryable = retryable;
    }

    /** 机器可判别的拒绝原因（稳定值，进 `data.reason`）。 */
    public String getReason() {
        return reason;
    }

    /** 扫描结论类别（`INFECTED` / `UNAVAILABLE` / `TIMEOUT` / `ERROR`）。 */
    public String getScanStatus() {
        return scanStatus;
    }

    /** 客户端是否可原样重试。 */
    public boolean isRetryable() {
        return retryable;
    }
}
