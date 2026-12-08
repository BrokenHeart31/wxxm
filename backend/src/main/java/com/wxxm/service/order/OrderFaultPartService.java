package com.wxxm.service.order;

import com.wxxm.common.TimeFormats;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.domain.order.FaultPartCatalog;
import com.wxxm.domain.order.OrderStatus;
import com.wxxm.entity.Device;
import com.wxxm.entity.OrderFaultPart;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.OrderFaultPartMapper;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.vo.FaultPartVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 工单故障部件（`V20` / `ROUND-2` / 2.1）。
 *
 * <p><b>为什么值得单独一张表</b>：3D 部件只有和业务数据连起来才有价值。
 * 标记之后：诊断可以引用、质检可以复核、交付与售后可以追溯"这台机器当时坏在哪"。
 * 只在前端高亮是留不下任何证据的。
 *
 * <p><b>权限</b>：读 = 工单读权限；写 = `diagnosis:write` + 工单写权限
 * （"记录故障位置"属于诊断动作，不是随手点着玩）。
 *
 * <p><b>幂等</b>：同一工单同一部件只有一条（唯一键），重复标记不报错、不产生第二行。
 */
@Service
public class OrderFaultPartService {

    private static final int MAX_PART_NAME = 64;
    private static final int MAX_NOTE = 200;

    private final OrderFaultPartMapper mapper;
    private final RepairOrderMapper orderMapper;
    private final DeviceMapper deviceMapper;
    private final OrderAccessGuard accessGuard;
    private final AuditRecorder audit;

    public OrderFaultPartService(OrderFaultPartMapper mapper, RepairOrderMapper orderMapper, DeviceMapper deviceMapper,
                                 OrderAccessGuard accessGuard, AuditRecorder audit) {
        this.mapper = mapper;
        this.orderMapper = orderMapper;
        this.deviceMapper = deviceMapper;
        this.accessGuard = accessGuard;
        this.audit = audit;
    }

    /** 本单故障部件（按标记顺序）。 */
    public List<FaultPartVO> list(Long orderId, AuthPrincipal principal) {
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        List<FaultPartVO> out = new ArrayList<>();
        for (OrderFaultPart row : mapper.findByOrder(orderId)) {
            out.add(toVO(row));
        }
        return out;
    }

    /**
     * 标记故障部件（幂等）。
     *
     * @param orderId    工单
     * @param partId     结构部件标识
     * @param partName   部件名（前端目录快照）
     * @param deviceKind 设备形态
     * @param note       补充说明（可空）
     * @param principal  主体
     * @return 标记后的完整清单
     */
    @Transactional
    public List<FaultPartVO> mark(Long orderId, String partId, String partName, String deviceKind,
                                  String note, AuthPrincipal principal) {
        RepairOrder order = requireDiagnosisWrite(orderId, principal);
        String safePartId = requireText(partId, "部件标识", MAX_PART_NAME);
        requireText(partName, "部件名", MAX_PART_NAME);
        Device device = deviceMapper.lockActiveById(order.deviceId);
        FaultPartCatalog catalog = device == null || device.deviceKind == null ? null : FaultPartCatalog.valueOf(device.deviceKind.name());
        if (catalog == null) {
            throw new BadRequestException("设备类型待确认，请先由有权限的人员核对设备资料");
        }
        if (deviceKind == null || !catalog.name().equalsIgnoreCase(deviceKind.trim())) {
            throw new BadRequestException("设备形态和工单设备不一致");
        }
        String safeName = catalog.nameOf(safePartId);
        if (safeName == null) {
            throw new BadRequestException("部件不属于当前设备目录");
        }
        String safeNote = note == null ? null : (note.trim().length() > MAX_NOTE
                ? note.trim().substring(0, MAX_NOTE) : note.trim());

        OrderFaultPart existing = mapper.findByOrderAndPart(orderId, safePartId);
        if (existing != null) {
            if (!catalog.name().equals(existing.getDeviceKind())) {
                throw new BadRequestException("该部件已有不同设备形态的历史记录，请先核对设备档案");
            }
            // 同形态幂等，不覆盖上一位技师的记录。
            return list(orderId, principal);
        }
        OrderFaultPart row = new OrderFaultPart();
        row.setOrderId(orderId);
        row.setPartId(safePartId);
        row.setPartName(safeName);
        row.setDeviceKind(catalog.name());
        row.setNote(safeNote);
        row.setCreatedBy(AuditActor.current());
        mapper.insert(row);
        audit.record(new AuditEvent(AuditActor.current(), "order.fault_part.mark",
                order.orderNo, Map.of("partId", safePartId, "partName", safeName)));
        return list(orderId, principal);
    }

    /** 取消标记（幂等：不存在也返回成功语义）。 */
    @Transactional
    public List<FaultPartVO> unmark(Long orderId, String partId, AuthPrincipal principal) {
        RepairOrder order = requireDiagnosisWrite(orderId, principal);
        String safePartId = requireText(partId, "部件标识", MAX_PART_NAME);
        if (mapper.deleteByOrderAndPart(orderId, safePartId) > 0) {
            audit.record(new AuditEvent(AuditActor.current(), "order.fault_part.unmark",
                    order.orderNo, Map.of("partId", safePartId)));
        }
        return list(orderId, principal);
    }

    private static FaultPartVO toVO(OrderFaultPart row) {
        return new FaultPartVO(row.getPartId(), row.getPartName(), row.getDeviceKind(), row.getNote(),
                row.getCreatedBy(), TimeFormats.iso(row.getCreatedAt()));
    }

    private static String requireText(String value, String field, int max) {
        if (value == null || value.isBlank()) {
            throw new BadRequestException(field + "不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw new BadRequestException(field + "长度不得超过 " + max);
        }
        return trimmed;
    }

    private RepairOrder requireDiagnosisWrite(Long orderId, AuthPrincipal principal) {
        if (principal == null || principal.perms() == null || !principal.perms().contains("diagnosis:write")) {
            throw new ForbiddenException("只有具备诊断录入权限的岗位可以修改故障部件");
        }
        RepairOrder order = orderMapper.lockById(orderId);
        if (order == null) throw new NotFoundException("工单不存在");
        accessGuard.requireWrite(order, principal);
        if (OrderStatus.ofNullable(order.status) != OrderStatus.DIAGNOSING) {
            throw new BadRequestException("仅诊断中的工单可以修改故障部件");
        }
        return order;
    }
}
