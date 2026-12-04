package com.wxxm.service.order;

import com.wxxm.common.exception.ActiveOrderExistsException;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import org.springframework.stereotype.Component;

@Component
public class DeviceOrderGuard {
    private final DeviceMapper devices;
    private final RepairOrderMapper orders;
    private final OrderAccessGuard access;

    public DeviceOrderGuard(DeviceMapper devices, RepairOrderMapper orders, OrderAccessGuard access) {
        this.devices = devices;
        this.orders = orders;
        this.access = access;
    }

    public void requireNoActiveOrder(Long deviceId, AuthPrincipal principal) {
        if (devices.lockActiveById(deviceId) == null) {
            throw new BadRequestException("设备不存在或已删除");
        }
        RepairOrder active = orders.findActiveByDeviceId(deviceId);
        if (active == null) {
            return;
        }
        if (!access.canRead(active, principal)) {
            throw new ActiveOrderExistsException();
        }
        OrderStatus status = OrderStatus.of(active.status);
        throw new ActiveOrderExistsException(active.id, active.orderNo, status.getCode(), status.getLabel());
    }
}
