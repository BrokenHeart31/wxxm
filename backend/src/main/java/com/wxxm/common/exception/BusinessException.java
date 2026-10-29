package com.wxxm.common.exception;

/**
 * 业务规则拒绝：HTTP 200 + code != 0（ADR-0044 两层语义）。
 *
 * <p>用于**业务前置不满足**（`4103`/`4104`/`4105`/`4107`/`4108`/`4201`/`4401`/`4402`）。
 *
 * <p>**刻意不再提供「把非法迁移包装成 HTTP 200」的静态工厂方法**（`docs/design/11-p2-core-loop-arch.md` §5.5）：
 * 它把"非法状态迁移"包装成 HTTP 200 的响应，任何人 `import static` 一下就绕过了 `ADR-0052`。
 * 非法迁移的唯一出口是
 * {@link IllegalTransitionException}（`4101`）与 {@link TerminalStateException}（`4102`），
 * 二者直接继承 {@link ApiException}，由 `GlobalExceptionHandler` 映射成**真实 HTTP 400**。
 */
public class BusinessException extends ApiException {

    private final Object data;

    public BusinessException(int code, String message) {
        this(code, message, null);
    }

    public BusinessException(int code, String message, Object data) {
        super(code, message);
        this.data = data;
    }

    /** 业务失败时返回的 data（可为 null；机器可判别字段放这里，如 reason）。 */
    public Object getData() {
        return data;
    }

    public static BusinessException of(int code, String message) {
        return new BusinessException(code, message);
    }
}
