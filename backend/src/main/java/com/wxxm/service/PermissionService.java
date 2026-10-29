package com.wxxm.service;

import com.wxxm.mapper.RbacMapper;
import com.wxxm.vo.RoleItem;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 权限加载（唯一入口）。
 *
 * <p>SQL 口径见 {@link RbacMapper}：**不过滤 sys_menu.status**（菜单状态只管渲染），
 * **必须过滤 sys_role.status = 1**（停用角色 = 授权整体失效，`ADR-0053`）。
 * 权限只能来自经过认证的账号与其服务端授权关系，**不接受客户端传来的 role / permissions**。
 */
@Service
public class PermissionService {

    private final RbacMapper rbacMapper;

    public PermissionService(RbacMapper rbacMapper) {
        this.rbacMapper = rbacMapper;
    }

    public List<String> loadPermCodes(String username) {
        List<String> codes = rbacMapper.findPermCodesByUsername(username);
        return codes == null ? List.of() : List.copyOf(codes);
    }

    public List<RoleItem> loadRoles(String username) {
        List<RoleItem> roles = rbacMapper.findRolesByUsername(username);
        return roles == null ? List.of() : List.copyOf(roles);
    }
}
