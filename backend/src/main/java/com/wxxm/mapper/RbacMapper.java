package com.wxxm.mapper;

import com.wxxm.vo.RoleItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * RBAC 读取路径：sys_user_role -> sys_role -> sys_role_menu -> sys_menu。
 *
 * <p>口径写死（T-P111 门禁 4 + STATUS R17）：
 * <ul>
 *   <li>**禁止**追加 sys_menu.status 过滤 —— 菜单隐藏不等于权限撤销；</li>
 *   <li>**禁止**追加 sys_role.status 过滤 —— 同上，语义待 T-P107 裁决；</li>
 *   <li>只按 u.deleted_at IS NULL 排除软删账号（契约给的口径）。</li>
 * </ul>
 * 反例测试：db/verify 与 AuthFlowIT 的 status=0 菜单夹具（TECH 的权限码必须仍被加载）。
 */
@Mapper
public interface RbacMapper {

    @Select("""
            SELECT DISTINCT m.perm_code
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
              JOIN sys_role_menu rm ON rm.role_id = ur.role_id
              JOIN sys_menu m ON m.id = rm.menu_id
             WHERE u.username = #{username}
               AND u.deleted_at IS NULL
               AND m.perm_code IS NOT NULL
             ORDER BY m.perm_code
            """)
    List<String> findPermCodesByUsername(@Param("username") String username);

    @Select("""
            SELECT DISTINCT r.code AS code, r.name AS name
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
              JOIN sys_role r ON r.id = ur.role_id
             WHERE u.username = #{username}
               AND u.deleted_at IS NULL
             ORDER BY r.code
            """)
    List<RoleItem> findRolesByUsername(@Param("username") String username);
}
