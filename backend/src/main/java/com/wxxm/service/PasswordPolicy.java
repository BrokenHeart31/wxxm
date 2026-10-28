package com.wxxm.service;

import java.util.Locale;
import java.util.Set;

/**
 * 开发期口令策略（纯函数，可单测）。
 *
 * <p>拒绝：空 / 长度不在 8~72（BCrypt 上限 72 字节）/ 占位串 CHANGE_ME 与常见弱口令。
 * 错误信息**只说明原因、不回显口令本身**。
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    public static final int MAX_LENGTH = 72;

    /** 占位值与常见默认口令（小写比较）。 */
    private static final Set<String> DENYLIST = Set.of(
            "change_me", "changeme", "change-me", "password", "passw0rd", "12345678", "123456789",
            "admin123", "root1234", "qwerty123", "wxxm1234", "test1234", "letmein1");

    private PasswordPolicy() {
    }

    public static void validate(String rawPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalArgumentException("开发口令不能为空");
        }
        if (rawPassword.length() < MIN_LENGTH || rawPassword.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "开发口令长度必须在 " + MIN_LENGTH + "~" + MAX_LENGTH + " 之间（BCrypt 上限 72）");
        }
        String normalized = rawPassword.trim().toLowerCase(Locale.ROOT);
        if (DENYLIST.contains(normalized)) {
            throw new IllegalArgumentException("拒绝占位/弱口令：不得使用 CHANGE_ME 或常见默认口令");
        }
    }
}
