package com.wxxm.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** V25：只保存会话标识和可轮换的 jti，不保存令牌。 */
@Mapper
public interface AuthSessionMapper {
    @Insert("""
            INSERT INTO sys_auth_session (sid, user_id, refresh_jti, expires_at, created_by, updated_by)
            VALUES (#{sid}, #{userId}, #{jti}, DATE_ADD(NOW(3), INTERVAL #{ttl} SECOND), #{actor}, #{actor})
            """)
    int create(@Param("sid") String sid, @Param("userId") Long userId,
               @Param("jti") String jti, @Param("ttl") long ttl, @Param("actor") String actor);

    @Select("""
            SELECT COUNT(*) FROM sys_auth_session
            WHERE sid = #{sid} AND user_id = #{userId} AND revoked_at IS NULL AND expires_at > NOW(3)
            """)
    int countActive(@Param("sid") String sid, @Param("userId") Long userId);

    @Update("""
            UPDATE sys_auth_session
            SET refresh_jti = #{newJti}, expires_at = DATE_ADD(NOW(3), INTERVAL #{ttl} SECOND),
                updated_by = #{actor}, updated_at = NOW(3)
            WHERE sid = #{sid} AND user_id = #{userId} AND refresh_jti = #{oldJti}
              AND revoked_at IS NULL AND expires_at > NOW(3)
            """)
    int rotate(@Param("sid") String sid, @Param("userId") Long userId,
               @Param("oldJti") String oldJti, @Param("newJti") String newJti,
               @Param("ttl") long ttl, @Param("actor") String actor);

    @Update("""
            UPDATE sys_auth_session SET revoked_at = NOW(3), updated_at = NOW(3), updated_by = #{actor}
            WHERE sid = #{sid} AND user_id = #{userId} AND revoked_at IS NULL
            """)
    int revoke(@Param("sid") String sid, @Param("userId") Long userId, @Param("actor") String actor);

    @Update("""
            UPDATE sys_auth_session SET revoked_at = NOW(3), updated_at = NOW(3), updated_by = #{actor}
            WHERE user_id = #{userId} AND revoked_at IS NULL
            """)
    int revokeAll(@Param("userId") Long userId, @Param("actor") String actor);
}
