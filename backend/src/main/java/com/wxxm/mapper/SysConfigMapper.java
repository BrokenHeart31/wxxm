package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.SysConfig;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** 运行期配置读写（`T-P616`）。条件更新承担并发保护，不使用悲观锁。 */
@Mapper
public interface SysConfigMapper extends BaseMapper<SysConfig> {

    @Select("""
            SELECT * FROM sys_config ORDER BY config_group, config_key
            """)
    List<SysConfig> findAll();

    @Select("""
            SELECT * FROM sys_config WHERE config_key = #{key} LIMIT 1
            """)
    SysConfig findByKey(@Param("key") String key);

    /**
     * 条件更新：版本不符则影响 0 行（调用方翻成 409）。
     *
     * <p>不用 `SELECT ... FOR UPDATE`：配置写入是低频管理动作，
     * 乐观并发足够，且避免长事务持锁挡住读。
     */
    @Update("""
            UPDATE sys_config
               SET config_value = #{value},
                   value_version = value_version + 1,
                   updated_by = #{actor},
                   updated_at = CURRENT_TIMESTAMP(3)
             WHERE config_key = #{key} AND value_version = #{expectedVersion}
            """)
    int updateValue(@Param("key") String key, @Param("value") String value,
                    @Param("expectedVersion") int expectedVersion, @Param("actor") String actor);
}
