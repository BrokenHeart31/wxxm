package com.wxxm.common;

import com.wxxm.common.exception.BadRequestException;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 查询参数白名单（`QA115R2-D04` 的通用修法）。
 *
 * <p>`QA115R2-D04` 的根因不是"漏了 `sort`"，而是**每个端点手工列举要拒绝的参数**——于是漏一个就静默 200。
 * 本类反过来做：给出该端点**允许**的参数集合，其余一律 `400`。
 * 这样新增一个"顺手加"的参数（`includeStock`、`sort`、`includeOrders`…）会立刻被拦，而不是悄悄生效。
 *
 * <p>与请求体那侧 {@link JsonBody#rejectUnknown} 是同一策略，只是作用在 query string 上。
 */
public final class QueryParams {

    private QueryParams() {
    }

    /**
     * 拒绝未声明查询参数。
     *
     * @param params  控制器收到的全部 query 参数（Spring 绑定的 `Map<String,String>`）
     * @param allowed 该端点允许的参数名
     * @param where   出错位置（进错误消息，如 `GET /orders`）
     * @throws BadRequestException 出现未声明参数
     */
    public static void rejectUnknown(Map<String, String> params, Set<String> allowed, String where) {
        if (params == null || params.isEmpty()) {
            return;
        }
        Set<String> unknown = new LinkedHashSet<>();
        for (String name : params.keySet()) {
            if (!allowed.contains(name)) {
                unknown.add(name);
            }
        }
        if (!unknown.isEmpty()) {
            throw new BadRequestException(where + " 不支持查询参数：" + String.join(",", unknown));
        }
    }

    /**
     * 取可空字符串参数（空串归一成 null）。
     *
     * @param params 参数表
     * @param name   参数名
     * @return 值或 null
     */
    public static String str(Map<String, String> params, String name) {
        if (params == null) {
            return null;
        }
        String value = params.get(name);
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
