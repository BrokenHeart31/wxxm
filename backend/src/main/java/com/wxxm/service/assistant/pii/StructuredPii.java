package com.wxxm.service.assistant.pii;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 已知结构化个人信息（`P5 四轮` / `ADR-0077`）。
 *
 * <p><b>为什么需要它</b>：通用正则只能识别"长得像手机号"的串，识别不了"张伟"这种
 * 无标签姓名，也识别不了"望京西路 88 号"这种无标签地址。真正可靠的做法是拿
 * **本工单已知的客户资料**做精确实体替换——名字就是那个名字，替换掉不会有歧义。
 *
 * <p><b>来源边界</b>：只允许来自本工单可见的 `customer` / `device` / `repair_order` 字段，
 * 不跨工单、不查全局客户库（避免把别的客户资料拉进本次请求）。
 *
 * @param names    客户姓名、收货人姓名（去重、去空）
 * @param phones   客户手机号、收货人手机号
 * @param serials  设备序列号
 * @param emails   已知邮箱（当前库无此字段，保留扩展位）
 * @param addresses 已知地址（当前库无结构化地址字段，保留扩展位）
 */
public record StructuredPii(List<String> names, List<String> phones, List<String> serials,
                            List<String> emails, List<String> addresses) {

    /** 空集（工单没有客户/设备时使用；此时只能依赖模式识别）。 */
    public static final StructuredPii EMPTY = new StructuredPii(List.of(), List.of(), List.of(),
            List.of(), List.of());

    /**
     * 归一化：去空、去重、按长度降序。
     *
     * <p>按长度降序很重要：先替换"张伟民"再替换"张伟"，否则会把长名字切成半截。
     */
    public StructuredPii {
        names = normalize(names);
        phones = normalize(phones);
        serials = normalize(serials);
        emails = normalize(emails);
        addresses = normalize(addresses);
    }

    /** 是否一条已知资料都没有（用于判断"无法用结构化资料兜底"）。 */
    public boolean isEmpty() {
        return names.isEmpty() && phones.isEmpty() && serials.isEmpty()
                && emails.isEmpty() && addresses.isEmpty();
    }

    /** 所有已知值的并集（供残留检测使用）。 */
    public Set<String> allValues() {
        Set<String> all = new LinkedHashSet<>();
        all.addAll(names);
        all.addAll(phones);
        all.addAll(serials);
        all.addAll(emails);
        all.addAll(addresses);
        return all;
    }

    private static List<String> normalize(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String item : raw) {
            if (item == null) {
                continue;
            }
            String value = item.trim();
            if (value.length() >= 2) {
                unique.add(value);
            }
        }
        List<String> out = new ArrayList<>(unique);
        out.sort(Comparator.comparingInt(String::length).reversed());
        return List.copyOf(out);
    }
}
