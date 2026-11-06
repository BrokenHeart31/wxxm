package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.SysAuditLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_audit_log 访问。
 *
 * <p>只有 INSERT 与 SELECT：表上的触发器（V16）会拒绝 UPDATE / DELETE，
 * 因此**不要**在此接口上提供修改方法，也不要使用 `BaseMapper` 的 update/delete 默认方法。
 */
@Mapper
public interface SysAuditLogMapper extends BaseMapper<SysAuditLog> {
}
