package com.wxxm.mapper;

import com.wxxm.vo.CustomerRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** customer 读取（仅 CUSTOMER 主体 /auth/me 需要的最小查询）。 */
@Mapper
public interface CustomerMapper {

    /** 只读 customer（api-spec 第 2.1 节 /auth/me 第 7 项）。 */
    @Select("""
            SELECT id, name, phone
              FROM customer
             WHERE id = #{id}
               AND deleted_at IS NULL
             LIMIT 1
            """)
    CustomerRow findActiveById(@Param("id") Long id);
}
