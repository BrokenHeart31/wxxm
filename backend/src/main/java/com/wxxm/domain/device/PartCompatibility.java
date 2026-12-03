package com.wxxm.domain.device;

import com.wxxm.common.ApiCode;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.entity.Device;
import com.wxxm.entity.Part;

public enum PartCompatibility {
    MATCHED, INCOMPATIBLE, UNCONFIRMED, UNCLASSIFIED, DISABLED;

    public static PartCompatibility assess(Part part, Device device) {
        if (part == null || part.getDeletedAt() != null || !Integer.valueOf(1).equals(part.getStatus())) return DISABLED;
        if (part.getDeviceKind() == null) return UNCLASSIFIED;
        if (device == null || device.deviceKind == null) return UNCONFIRMED;
        if (part.getDeviceKind() != device.deviceKind) return INCOMPATIBLE;
        if (part.getCompatibleModel() == null || part.getCompatibleBrand() == null) return UNCONFIRMED;
        return DeviceModelCatalog.sameModel(part.getCompatibleBrand(), part.getCompatibleModel(), device.brand, device.model)
                ? MATCHED : INCOMPATIBLE;
    }

    public boolean selectable(Device device) {
        return this == MATCHED || (this == UNCLASSIFIED && device != null && device.deviceKind == null);
    }

    public static void requireSelectable(Part part, Device device) {
        PartCompatibility compatibility = assess(part, device);
        if (compatibility.selectable(device)) return;
        String message = switch (compatibility) {
            case DISABLED -> "配件不存在或已停用";
            case INCOMPATIBLE -> "该配件不适配本单设备，请选择已确认适配的配件";
            case UNCLASSIFIED -> "配件类别待整理，请联系库存人员核对";
            default -> "配件适配待确认，请联系库存人员核对型号适配依据";
        };
        throw new BusinessException(ApiCode.PRECONDITION_FAILED, message);
    }
}
