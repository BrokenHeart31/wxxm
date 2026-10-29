package com.wxxm.mapper;

import com.wxxm.vo.AfterSalesCaseRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * `after_sales_case` 的**只读**访问（`V7__after_sales.sql` §3.21）。
 *
 * <p>本段只用它校验建单的 `sourceCaseId` 前置（`endpoints-order.md §1 ⑤`：事件 `status=4`、
 * `type=1`、属于同一 `customer_id`）。售后事件端点归 `T-P211`，故本接口**只有一条查询**。
 *
 * <p>**不写原单任何列**（`A-I1`）：本接口连写方法都不提供，从接口形状上排除误用。
 */
@Mapper
public interface AfterSalesCaseMapper {

    /**
     * 按主键读取售后事件。
     *
     * @param id 事件 id
     * @return 事件；不存在返回 null
     */
    @Select("SELECT id, case_no, order_id, type, status, reason, refund_amount, new_order_id, created_by "
            + "FROM after_sales_case WHERE id = #{id}")
    AfterSalesCaseRow findById(@Param("id") Long id);
}
