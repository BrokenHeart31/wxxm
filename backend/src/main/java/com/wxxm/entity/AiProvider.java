package com.wxxm.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * AI Provider 在线配置（`V19` / `ROUND-2` / `ADR-0088`）。
 *
 * <p>**不含密钥本体**：只存 `secret_name` 指向 {@link SysSecret} 的名字。
 * 这样任何一次"查配置"都不会把密文带进日志或审计快照。
 */
@TableName("ai_provider")
public class AiProvider {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 稳定标识：`ollama` / `deepseek`。 */
    private String providerCode;
    /** `LOCAL` / `CLOUD`。 */
    private String providerKind;
    private String displayName;
    private String baseUrl;
    private String model;
    /** 候选模型（逗号分隔；由"刷新模型"回填，可为空）。 */
    private String modelOptions;
    /** 结构化输出档位：`json_schema` / `json_object` / `none`（仅云端 Provider 使用）。 */
    private String structuredOutput;
    private Integer enabled;
    private String secretName;
    private Integer rowVersion;
    private String createdBy;
    private LocalDateTime createdAt;
    private String updatedBy;
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getProviderKind() {
        return providerKind;
    }

    public void setProviderKind(String providerKind) {
        this.providerKind = providerKind;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public String getModelOptions() {
        return modelOptions;
    }

    public void setModelOptions(String modelOptions) {
        this.modelOptions = modelOptions;
    }

    public String getStructuredOutput() {
        return structuredOutput;
    }

    public void setStructuredOutput(String structuredOutput) {
        this.structuredOutput = structuredOutput;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public String getSecretName() {
        return secretName;
    }

    public void setSecretName(String secretName) {
        this.secretName = secretName;
    }

    public Integer getRowVersion() {
        return rowVersion;
    }

    public void setRowVersion(Integer rowVersion) {
        this.rowVersion = rowVersion;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
