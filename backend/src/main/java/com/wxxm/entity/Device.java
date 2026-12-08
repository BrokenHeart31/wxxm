package com.wxxm.entity;

import com.wxxm.domain.device.DeviceKind;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * `device` 映射（DDL `V2__master_data.sql` §3.8）。
 *
 * <p>`uk_device_sn(sn, active_flag)` 是"一机一档"的硬约束（`07 §5.4.7`）；`active_flag` 是生成列，**不映射**。
 * `purchase_date` / `purchase_channel` / `warranty_months` 是保修规则的**全部**输入（`11 §4.2 T-P215` 表）。
 */
public class Device {

    public Long id;
    public Long customerId;
    public String brand;
    public String model;
    public DeviceKind deviceKind;
    public String sn;
    public LocalDate purchaseDate;
    public String purchaseChannel;
    public Integer warrantyMonths;
    public LocalDateTime deletedAt;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
