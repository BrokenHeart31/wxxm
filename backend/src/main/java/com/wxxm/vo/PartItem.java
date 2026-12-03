package com.wxxm.vo;

import com.wxxm.domain.device.DeviceKind;
import com.wxxm.domain.device.PartCompatibility;

/**
 * `GET /api/parts` 的单行结果（endpoints-quote-part §8 ⑩/⑭，字段名逐字对照契约）。
 *
 * @param partId   part.id
 * @param code     part.code
 * @param name     part.name
 * @param unit     part.unit
 * @param refPrice part.ref_price，**字符串 2 位小数**（不用 double，避免二进制浮点误差）
 * @param status   part.status（1 启用 / 0 停用）
 */
public record PartItem(Long partId, String code, String name, String unit, String refPrice, Integer status,
                       DeviceKind deviceKind,
                       String category,
                       String compatibleBrand,
                       String compatibleModel,
                       PartCompatibility compatibility,
                       boolean selectable) {
}
