package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.Branch;
import org.apache.ibatis.annotations.Mapper;

/** branch 访问（V1）。网点只读 + 计数，删除/停用不在本轮范围（业务规则未定，见 ADR-0080）。 */
@Mapper
public interface BranchMapper extends BaseMapper<Branch> {
}
