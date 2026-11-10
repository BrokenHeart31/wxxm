package com.wxxm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 工单故障部件（`V20` / `ROUND-2` / 2.1）。
 *
 * <p>把"这台设备的哪一块坏了"从口头描述变成可追溯记录：诊断、质检、交付、售后
 * 都能读到同一份部件清单。
 */
@TableName("order_fault_part")
public class OrderFaultPart {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    /** 3D 结构部件稳定标识（如 `display` / `laptop-battery`）。 */
    private String partId;
    /** 部件名快照（目录改名后历史仍可读）。 */
    private String partName;
    private String deviceKind;
    private String note;
    private String createdBy;
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public String getPartId() {
        return partId;
    }

    public void setPartId(String partId) {
        this.partId = partId;
    }

    public String getPartName() {
        return partName;
    }

    public void setPartName(String partName) {
        this.partName = partName;
    }

    public String getDeviceKind() {
        return deviceKind;
    }

    public void setDeviceKind(String deviceKind) {
        this.deviceKind = deviceKind;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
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
}
