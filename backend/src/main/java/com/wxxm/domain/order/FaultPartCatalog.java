package com.wxxm.domain.order;

import java.util.Map;

import static java.util.Map.entry;

/** Structure identifiers used in device diagrams. Inventory SKUs have a separate identity. */
public enum FaultPartCatalog {
    TABLET(Map.of("display", "屏幕总成", "chassis-middle", "中框", "back-cover", "后盖",
                    "mainboard", "主板", "battery", "电池", "tablet-speakers", "四扬声器系统",
                    "charging-port", "充电接口", "rear-camera", "后置摄像头")),
    LAPTOP(Map.ofEntries(entry("laptop-display", "屏幕总成"), entry("chassis-bottom", "底壳"),
                    entry("keyboard", "键盘"), entry("trackpad", "触控板"), entry("laptop-mainboard", "主板"),
                    entry("heatsink", "散热模组"), entry("fan-left", "左风扇"), entry("fan-right", "右风扇"),
                    entry("laptop-battery", "电池"), entry("ssd", "固态硬盘"), entry("memory", "内存"),
                    entry("laptop-speakers", "扬声器"), entry("io-ports", "接口"),
                    entry("power-button", "电源键"), entry("webcam", "摄像头"))),
    PHONE(Map.ofEntries(entry("display", "屏幕总成"), entry("chassis-middle", "中框与后盖"),
                    entry("rear-camera", "后置摄像头"), entry("mainboard", "主板"), entry("battery", "电池"),
                    entry("charging-port", "充电接口"), entry("speaker-module", "扬声器模块"),
                    entry("haptic", "振动马达"), entry("buttons", "侧边按键"),
                    entry("front-camera", "前置摄像头"), entry("speaker", "听筒")));

    private final Map<String, String> names;

    FaultPartCatalog(Map<String, String> names) {
        this.names = names;
    }

    public String nameOf(String id) {
        return names.get(id);
    }

}
