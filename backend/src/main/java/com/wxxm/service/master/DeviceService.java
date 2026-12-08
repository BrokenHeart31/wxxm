package com.wxxm.service.master;

import com.wxxm.common.PageQuery;
import com.wxxm.common.TimeFormats;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.domain.device.DeviceKind;
import com.wxxm.domain.device.DeviceModelCatalog;
import com.wxxm.entity.Device;
import com.wxxm.mapper.DeviceMapper;
import com.wxxm.vo.DeviceItem;
import com.wxxm.vo.PageResult;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/**
 * 设备档案（`T-P201`）：`sn` 活跃唯一（`uk_device_sn`）即"一机一档"（`07 §5.4.7`）。
 *
 * <p>三条口径：
 * <ol>
 *   <li>`sn` 命中活跃设备 → 校验 `customer_id` **相同**（不同 → 400，禁止把别人的机器挂到本客户名下）；</li>
 *   <li>未命中 → INSERT；并发撞 `uk_device_sn`（`1062`）→ **事务内重查一次**再决定复用（`§1 ⑨`）；</li>
 *   <li>`purchaseDate ≤ 今天`、`warrantyMonths ∈ [0,600]` 在入口校验（`§1 ⑤`），否则 400——
 *       这两个值是保修规则的输入，脏数据会让判定结果不可解释（`AGENTS §7.2` fail-loud）。</li>
 * </ol>
 */
@Service
public class DeviceService {

    /** 质保月数上限（`endpoints-order.md §1 ⑤`）。 */
    private static final int MAX_WARRANTY_MONTHS = 600;

    private final DeviceMapper deviceMapper;

    public DeviceService(DeviceMapper deviceMapper) {
        this.deviceMapper = deviceMapper;
    }

    /**
     * 按 `sn` 解析或新建设备。
     *
     * @param customerId      归属客户 id（必填）
     * @param brand           品牌（必填 ≤64）
     * @param model           型号（必填 ≤64）
     * @param sn              序列号（必填 1~64，且**不得含空白字符**）
     * @param purchaseDate    购买日期（可空，不得晚于今天）
     * @param purchaseChannel 购买渠道（可空 ≤64）
     * @param warrantyMonths  质保月数（可空，0~600）
     * @return 已存在的同一设备，或新建的设备（`id` 已回填）
     * @throws BadRequestException `sn` 已归属其它客户 / 入参非法
     */
    public Device resolveOrCreate(Long customerId, String brand, String model, String sn,
                                  LocalDate purchaseDate, String purchaseChannel, Integer warrantyMonths,
                                  DeviceKind deviceKind) {
        if (customerId == null) {
            throw new BadRequestException("device 归属客户不能为空");
        }
        String normalizedBrand = requireText(brand, "device.brand", 64);
        String normalizedModel = requireText(model, "device.model", 64);
        String normalizedSn = requireText(sn, "device.sn", 64);
        if (!normalizedSn.equals(normalizedSn.strip()) || containsWhitespace(normalizedSn)) {
            throw new BadRequestException("device.sn 不得包含空白字符");
        }
        if (purchaseDate != null && purchaseDate.isAfter(LocalDate.now())) {
            throw new BadRequestException("device.purchaseDate 不得晚于今天");
        }
        if (purchaseChannel != null && purchaseChannel.length() > 64) {
            throw new BadRequestException("device.purchaseChannel 长度不得超过 64");
        }
        if (warrantyMonths != null && (warrantyMonths < 0 || warrantyMonths > MAX_WARRANTY_MONTHS)) {
            throw new BadRequestException("device.warrantyMonths 必须在 0 ~ " + MAX_WARRANTY_MONTHS + " 之间");
        }

        Device existing = deviceMapper.findActiveBySn(normalizedSn);
        if (existing != null) {
            return reuseOrConflict(existing, customerId, normalizedSn);
        }
        Device created = new Device();
        created.customerId = customerId;
        created.brand = normalizedBrand;
        created.model = normalizedModel;
        created.deviceKind = deviceKind == null
                ? DeviceModelCatalog.match(normalizedBrand, normalizedModel).deviceKind() : deviceKind;
        created.sn = normalizedSn;
        created.purchaseDate = purchaseDate;
        created.purchaseChannel = purchaseChannel;
        created.warrantyMonths = warrantyMonths;
        created.createdBy = AuditActor.current();
        try {
            deviceMapper.insert(created);
            return created;
        } catch (DataIntegrityViolationException duplicate) {
            // 并发建同 sn 设备：事务内重查一次（§1 ⑨ 明确要求，不许把 1062 直接抛给用户）
            Device raced = deviceMapper.findActiveBySn(normalizedSn);
            if (raced == null) {
                throw new BadRequestException("设备建档失败：序列号唯一键冲突后仍查不到记录，请重试");
            }
            return reuseOrConflict(raced, customerId, normalizedSn);
        }
    }

    private static Device reuseOrConflict(Device existing, Long customerId, String sn) {
        if (!customerId.equals(existing.customerId)) {
            throw new BadRequestException("设备序列号 " + sn + " 已归属其它客户（id=" + existing.customerId + "）");
        }
        return existing;
    }

    /**
     * 按 id 取**未删除**设备。
     *
     * @param deviceId 设备 id
     * @return 设备
     * @throws NotFoundException 不存在或已软删
     */
    public Device requireActive(Long deviceId) {
        if (deviceId == null) {
            throw new BadRequestException("deviceId 不能为空");
        }
        Device device = deviceMapper.findActiveById(deviceId);
        if (device == null) {
            throw new NotFoundException("设备不存在");
        }
        return device;
    }

    /**
     * 设备分页查询（`GET /api/devices`）。
     *
     * @param current    页码（≥1）
     * @param size       每页条数（1~100）
     * @param sn         序列号精确（可空）
     * @param customerId 归属客户（可空）
     * @param brand      品牌模糊（可空）
     * @return 分页结果
     */
    public PageResult<DeviceItem> list(long current, long size, String sn, Long customerId, String brand) {
        PageQuery page = PageQuery.of(current, size);
        String normalizedSn = trimToNull(sn);
        String normalizedBrand = trimToNull(brand);
        long total = deviceMapper.countPage(normalizedSn, customerId, normalizedBrand);
        if (total == 0) {
            return PageResult.of(List.of(), 0L, current, size);
        }
        List<DeviceItem> records = deviceMapper
                .findPage(normalizedSn, customerId, normalizedBrand, page.offset(), (int) size)
                .stream()
                .map(row -> new DeviceItem(row.id, row.customerId, row.brand, row.model, row.deviceKind,
                        DeviceModelCatalog.structureKind(row.deviceKind, row.brand, row.model), row.sn,
                        TimeFormats.date(row.purchaseDate), row.purchaseChannel, row.warrantyMonths))
                .toList();
        return PageResult.of(records, total, current, size);
    }

    private static boolean containsWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new BadRequestException(field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BadRequestException(field + " 长度不得超过 " + maxLength);
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
