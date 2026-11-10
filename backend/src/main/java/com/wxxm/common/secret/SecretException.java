package com.wxxm.common.secret;

/**
 * 密钥保险箱异常（`ROUND-2` / 三）。
 *
 * <p>单独成类的原因：上层需要区分"密钥不可用"与"业务校验失败"。
 * 前者要提示用户"重新填写 API Key"，后者要给出具体的业务原因，不能用同一句
 * "操作失败"把两者混在一起。
 */
public class SecretException extends RuntimeException {

    public SecretException(String message) {
        super(message);
    }

    public SecretException(String message, Throwable cause) {
        super(message, cause);
    }
}
