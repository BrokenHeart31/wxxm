package com.wxxm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.wxxm.domain.device.DeviceKind;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * part 映射（`V2__master_data.sql` §3.9）。
 *
 * <p>注意两点：
 * <ul>
 *   <li>{@code active_flag} 是 STORED **生成列**（`IF(deleted_at IS NULL,1,NULL)`）——**不映射**到实体，
 *       否则 INSERT / UPDATE 会尝试写生成列而被 MySQL 拒绝；</li>
 *   <li>逻辑删除口径是 {@code deleted_at IS NULL}，不是 MP 的 {@code @TableLogic}（全项目统一显式 SQL）。</li>
 * </ul>
 */
@TableName("part")
public class Part {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String code;
    private String name;
    private String unit;
    /** DECIMAL(12,2)：参考价，出网前由服务层统一格式化为 2 位小数字符串。 */
    private BigDecimal refPrice;
    private Integer status;
    private DeviceKind deviceKind;
    private String category;
    private String compatibleBrand;
    private String compatibleModel;
    private LocalDateTime deletedAt;
    private String createdBy;
    private LocalDateTime createdAt;
    private String updatedBy;
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getUnit() {
        return unit;
    }

    public void setUnit(String unit) {
        this.unit = unit;
    }

    public BigDecimal getRefPrice() {
        return refPrice;
    }

    public void setRefPrice(BigDecimal refPrice) {
        this.refPrice = refPrice;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public DeviceKind getDeviceKind() { return deviceKind; }

    public String getCategory() { return category; }

    public String getCompatibleBrand() { return compatibleBrand; }

    public String getCompatibleModel() { return compatibleModel; }

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
