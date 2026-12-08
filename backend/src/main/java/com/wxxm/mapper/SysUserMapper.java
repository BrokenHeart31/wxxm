package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.SysUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** sys_user 访问（只做骨架期需要的最小查询，不提前铺业务 Mapper）。 */
@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {

    /** 按登录名取**未软删**的账号（不判断 status，停用判定由调用方显式做）。 */
    @Select("""
            SELECT id, username, password_hash, real_name, phone, branch_id, status, deleted_at,
                   row_version, created_by, created_at, updated_by, updated_at
              FROM sys_user
             WHERE username = #{username}
               AND deleted_at IS NULL
             LIMIT 1
            """)
    SysUser findActiveByUsername(@Param("username") String username);

    /** 记录一次成功登录（V16 新增列；只更新登录痕迹，不动业务字段）。 */
    @org.apache.ibatis.annotations.Update("""
            UPDATE sys_user
               SET last_login_at = CURRENT_TIMESTAMP(3), last_login_ip = #{ip}
             WHERE id = #{userId}
            """)
    int touchLogin(@Param("userId") Long userId, @Param("ip") String ip);
}
