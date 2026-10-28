package com.wxxm.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 登录请求（api-spec 第 2.1 节 login 第 4 项）。
 *
 * <p>白名单只有 username / password。契约禁止字段（role / perms / branchId / operator / rememberMe ...）
 * 以及任何未知字段都**不参与任何判定**，并由控制器显式拒绝为 400。
 * 用 JsonAnySetter 收集而不是静默忽略：静默忽略会让"客户端以为生效了"。
 */
public class LoginRequest {

    @NotBlank(message = "用户名不能为空")
    @Size(min = 1, max = 64, message = "用户名长度必须为 1~64")
    private String username;

    @NotBlank(message = "口令不能为空")
    @Size(min = 8, max = 72, message = "口令长度必须为 8~72")
    private String password;

    private final Map<String, Object> unknown = new LinkedHashMap<>();

    @JsonAnySetter
    public void putUnknown(String key, Object value) {
        unknown.put(key, value);
    }

    @JsonIgnore
    public boolean hasUnknownFields() {
        return !unknown.isEmpty();
    }

    @JsonIgnore
    public Set<String> unknownFieldNames() {
        return unknown.keySet();
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }
}
