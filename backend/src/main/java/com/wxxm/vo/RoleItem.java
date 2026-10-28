package com.wxxm.vo;

/** 角色条目（sys_role.code / name），既是 Mapper 结果类型，也是 /auth/me 的返回元素。 */
public class RoleItem {

    private String code;
    private String name;

    public RoleItem() {
    }

    public RoleItem(String code, String name) {
        this.code = code;
        this.name = name;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
