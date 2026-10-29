package com.wxxm.mapper;

import com.wxxm.vo.RoleItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * RBAC 读取路径：sys_user_role -> sys_role -> sys_role_menu -> sys_menu。
 *
 * <p>口径写死（`ADR-0053` 定稿于 T-P107，**取代** T-P111 的"两条都不过滤"）：
 * <ul>
 *   <li>**不过滤** `sys_menu.status` —— 菜单/按钮的 `status` 只管前端渲染，不参与鉴权。
 *       "临时禁用某接口"必须用"删 `sys_role_menu` 授权"表达，语义更准；</li>
 *   <li>**必须过滤** `sys_role.status = 1` —— 停用角色意味着该角色的授权**整体失效**，
 *       否则"停用角色"这个动作完全没有效果，是真实后门；</li>
 *   <li>只按 `u.deleted_at IS NULL` 排除软删账号（契约给的口径）。</li>
 * </ul>
 * 回归测试：`AuthFlowIT.shouldStillLoadPermsOfDisabledMenuRow`（停用菜单仍加载权限，正例）、
 * `DataScopeIT`（停用角色 → `perms` 为空且接口 403）。
 */
@Mapper
public interface RbacMapper {

    @Select("""
            SELECT DISTINCT m.perm_code
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
              JOIN sys_role r ON r.id = ur.role_id AND r.status = 1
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
              JOIN sys_role r ON r.id = ur.role_id AND r.status = 1
             WHERE u.username = #{username}
               AND u.deleted_at IS NULL
             ORDER BY r.code
            """)
    List<RoleItem> findRolesByUsername(@Param("username") String username);
}
