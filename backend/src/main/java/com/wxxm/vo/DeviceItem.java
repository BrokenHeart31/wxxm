package com.wxxm.vo;

import com.wxxm.domain.device.DeviceKind;

/**
 * `GET /api/devices` 的列表项（`endpoints-quote-part.md §11 ⑩`）。
 *
 * @param deviceId        设备 id
 * @param customerId      归属客户
 * @param brand           品牌
 * @param model           型号
 * @param deviceKind      档案已确认类型
 * @param structureKind   展示模板类型，允许从目录唯一匹配得出
 * @param sn              序列号（精确查询键）
 * @param purchaseDate    购买日期（`yyyy-MM-dd`，保修规则输入）
 * @param purchaseChannel 购买渠道（保修规则输入）
 * @param warrantyMonths  质保月数（保修规则输入）
 */
public record DeviceItem(long deviceId,
                         long customerId,
                         String brand,
                         String model,
                         DeviceKind deviceKind,
                         DeviceKind structureKind,
                         String sn,
                         String purchaseDate,
                         String purchaseChannel,
                         Integer warrantyMonths) {
}
