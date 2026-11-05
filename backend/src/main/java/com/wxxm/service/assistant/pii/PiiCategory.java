package com.wxxm.service.assistant.pii;

/**
 * 脱敏类别闭集（`P5 四轮` / `ADR-0077`）。
 *
 * <p>只记类别、不记值：`model_call_log.pii_categories` 存的就是这些常量，
 * 用于事后回答"这次外发都做了哪些处理"，而不会把客户信息再复制一份到日志表。
 */
public final class PiiCategory {

    /** 姓名（结构化已知值，或"客户张伟"这类无标签识别）。 */
    public static final String NAME = "NAME";
    /** 手机号 / 座机。 */
    public static final String PHONE = "PHONE";
    /** 邮箱。 */
    public static final String EMAIL = "EMAIL";
    /** 身份证 / 证件号。 */
    public static final String ID_CARD = "ID_CARD";
    /** 银行卡 / 账号。 */
    public static final String BANK_CARD = "BANK_CARD";
    /** 地址（结构化已知值，或"某路 88 号"这类无标签识别）。 */
    public static final String ADDRESS = "ADDRESS";
    /** 设备序列号 / IMEI。 */
    public static final String DEVICE_SN = "DEVICE_SN";
    /** 无法判定类别的长数字标识（安全策略：拒绝外发而不是猜）。 */
    public static final String UNCLASSIFIED_ID = "UNCLASSIFIED_ID";

    private PiiCategory() {
    }
}
