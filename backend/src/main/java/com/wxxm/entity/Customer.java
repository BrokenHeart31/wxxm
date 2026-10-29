package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `customer` 映射（DDL `V2__master_data.sql` §3.7）。
 *
 * <p>`active_flag` 是 STORED **生成列**（`IF(deleted_at IS NULL,1,NULL)`）—— **绝不映射**，
 * 否则 INSERT/UPDATE 会尝试写生成列被 MySQL 拒绝。活跃唯一键 `uk_customer_phone(phone, active_flag)`
 * 由此实现"删除后可用同一手机号重建客户"（`ADR-0038`）。
 */
public class Customer {

    public Long id;
    public String name;
    /** 明文存，出网必须脱敏（`api-spec §1` 脱敏约定）。 */
    public String phone;
    /** 1 个人 / 2 企业。 */
    public Integer type;
    public String remark;
    public LocalDateTime deletedAt;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;
}
