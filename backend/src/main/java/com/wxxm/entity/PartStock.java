package com.wxxm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * part_stock 映射（`V2__master_data.sql` §3.10）：part × branch 余额 + 乐观锁版本。
 *
 * <p>数量一律 DECIMAL(12,2)（与流水同精度，禁止 INT/BIGINT 混入）；本任务只读，不写库存。
 * {@code uk_part_stock(part_id, branch_id)} 无行时**不造行**，由服务层返回全 0。
 */
@TableName("part_stock")
public class PartStock {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long partId;
    private Long branchId;
    /** DECIMAL(12,2)：在手量。 */
    private BigDecimal qtyOnHand;
    /** DECIMAL(12,2)：预留量。 */
    private BigDecimal qtyReserved;
    /** 乐观锁版本（INT；本任务的读路径只回显，不做条件更新）。 */
    private Integer version;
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

    public Long getPartId() {
        return partId;
    }

    public void setPartId(Long partId) {
        this.partId = partId;
    }

    public Long getBranchId() {
        return branchId;
    }

    public void setBranchId(Long branchId) {
        this.branchId = branchId;
    }

    public BigDecimal getQtyOnHand() {
        return qtyOnHand;
    }

    public void setQtyOnHand(BigDecimal qtyOnHand) {
        this.qtyOnHand = qtyOnHand;
    }

    public BigDecimal getQtyReserved() {
        return qtyReserved;
    }

    public void setQtyReserved(BigDecimal qtyReserved) {
        this.qtyReserved = qtyReserved;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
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
