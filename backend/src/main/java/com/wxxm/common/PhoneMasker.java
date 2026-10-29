package com.wxxm.common;

/**
 * 手机号出网脱敏（`api-spec §1`：客户手机号出网 `138****0000`）。
 *
 * <p>**唯一实现**：所有列表 / 详情 / 日志路径都必须走本类，不允许各端点各写一个 `substring`。
 * 口径：保留前 3 位与后 4 位，中间固定 4 个星号（不按真实长度输出星号数，避免泄露号段长度）；
 * 长度不足 7 位的异常值一律整体掩码，**不返回原值**（fail-closed）。
 */
public final class PhoneMasker {

    private PhoneMasker() {
    }

    /**
     * 脱敏手机号。
     *
     * @param phone 明文手机号（可空）
     * @return 脱敏串；null / 空白 / 过短输入返回 null 或全掩码（绝不返回可能可用的原值）
     */
    public static String mask(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String trimmed = phone.trim();
        if (trimmed.length() < 7) {
            return "****";
        }
        return trimmed.substring(0, 3) + "****" + trimmed.substring(trimmed.length() - 4);
    }
}
