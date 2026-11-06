package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.SysConfigHistory;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 配置变更流水（只追加；UPDATE/DELETE 由数据库触发器拒绝）。 */
@Mapper
public interface SysConfigHistoryMapper extends BaseMapper<SysConfigHistory> {

    @Select("""
            SELECT * FROM sys_config_history
             WHERE config_key = #{key}
             ORDER BY id DESC
             LIMIT #{limit}
            """)
    List<SysConfigHistory> findRecent(@Param("key") String key, @Param("limit") int limit);

    /** 按"变更后版本"定位某一次历史值（回滚目标）。 */
    @Select("""
            SELECT * FROM sys_config_history
             WHERE config_key = #{key} AND new_version = #{version}
             ORDER BY id DESC
             LIMIT 1
            """)
    SysConfigHistory findByNewVersion(@Param("key") String key, @Param("version") int version);

    /**
     * 按"变更前版本"定位：用于回滚到**第一次修改之前**的值。
     *
     * <p>初始版本（v1）没有对应的"变更后"历史行（种子写入不算一次变更），
     * 但第一次修改的历史行里记着 `old_value` 与 `old_version=1`。
     * 没有这个兜底，"回滚到初始值"会返回 404——那是功能缺口，不是正确的拒绝。
     */
    @Select("""
            SELECT * FROM sys_config_history
             WHERE config_key = #{key} AND old_version = #{version}
             ORDER BY id ASC
             LIMIT 1
            """)
    SysConfigHistory findByOldVersion(@Param("key") String key, @Param("version") int version);
}
