package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.SysSecret;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 密钥读写（`V19`）。
 *
 * <p>唯一的调用方是 {@code AiProviderSettingsService}；**不提供列表查询**，
 * 避免出现"顺手把整表查出来"的调用点。
 */
@Mapper
public interface SysSecretMapper extends BaseMapper<SysSecret> {

    @Select("SELECT * FROM sys_secret WHERE secret_name = #{name} LIMIT 1")
    SysSecret findByName(@Param("name") String name);

    @Select("SELECT COUNT(*) FROM sys_secret WHERE secret_name = #{name}")
    int countByName(@Param("name") String name);
}
