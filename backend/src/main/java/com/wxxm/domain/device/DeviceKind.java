package com.wxxm.domain.device;

import com.wxxm.common.exception.BadRequestException;

public enum DeviceKind {
    LAPTOP, PHONE, TABLET;

    public static DeviceKind parse(String value) {
        if (value == null) return null;
        for (DeviceKind kind : values()) {
            if (kind.name().equals(value)) return kind;
        }
        throw new BadRequestException("请选择电脑、手机或平板作为设备类型");
    }
}
