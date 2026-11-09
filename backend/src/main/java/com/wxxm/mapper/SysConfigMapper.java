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

    /**
     * 用**部署配置值**初始化尚未被管理员接管的行（`value_version = 1`，`ADR-0087`）。
     *
     * <p>为什么需要：种子行写的是"部署默认值"（如预算 0）。运维用环境变量调高预算时，
     * DB 行仍写着 0 并覆盖 ENV，页面还显示"这就是当前值"——典型的假生效。
     * 启动时把未接管的行对齐到真实部署值，页面显示的才是真的在跑的值。
     *
     * <p>`WHERE value_version = 1` 保证**不覆盖管理员已改过的值**（改过就是 2+）。
     * 多实例并发调用是幂等的（同一值反复写）。
     *
     * @return 1 = 已对齐；0 = 该行已被管理员接管（不动）
     */
    @Update("""
            UPDATE sys_config
               SET config_value = #{value},
                   default_value = #{value},
                   updated_by = #{actor},
                   updated_at = CURRENT_TIMESTAMP(3)
             WHERE config_key = #{key} AND value_version = 1
            """)
    int reconcileSeedValue(@Param("key") String key, @Param("value") String value,
                           @Param("actor") String actor);
}
