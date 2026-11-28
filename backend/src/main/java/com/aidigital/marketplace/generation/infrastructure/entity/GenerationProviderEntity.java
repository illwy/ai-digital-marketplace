package com.aidigital.marketplace.generation.infrastructure.entity;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("generation_provider")
public class GenerationProviderEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long ownerUserId;
    private String code;
    private String name;
    private String adapterCode;
    private String status;
    private String baseUrl;
    private String authType;
    private String authHeaderName;
    private String authQueryName;
    private String credentialEnvName;
    private String credentialCiphertext;
    private String submitPath;
    private String submitMethod;
    private String queryPath;
    private String queryMethod;
    private String cancelPath;
    private String cancelMethod;
    private String executionMode;
    private String requestTemplateJson;
    private String responseMappingJson;
    private String extraConfigJson;
    private Integer timeoutMs;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getOwnerUserId() { return ownerUserId; }
    public void setOwnerUserId(Long ownerUserId) { this.ownerUserId = ownerUserId; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getAdapterCode() { return adapterCode; }
    public void setAdapterCode(String adapterCode) { this.adapterCode = adapterCode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getAuthType() { return authType; }
    public void setAuthType(String authType) { this.authType = authType; }
    public String getAuthHeaderName() { return authHeaderName; }
    public void setAuthHeaderName(String authHeaderName) { this.authHeaderName = authHeaderName; }
    public String getAuthQueryName() { return authQueryName; }
    public void setAuthQueryName(String authQueryName) { this.authQueryName = authQueryName; }
    public String getCredentialEnvName() { return credentialEnvName; }
    public void setCredentialEnvName(String credentialEnvName) { this.credentialEnvName = credentialEnvName; }
    public String getCredentialCiphertext() { return credentialCiphertext; }
    public void setCredentialCiphertext(String credentialCiphertext) { this.credentialCiphertext = credentialCiphertext; }
    public String getSubmitPath() { return submitPath; }
    public void setSubmitPath(String submitPath) { this.submitPath = submitPath; }
    public String getSubmitMethod() { return submitMethod; }
    public void setSubmitMethod(String submitMethod) { this.submitMethod = submitMethod; }
    public String getQueryPath() { return queryPath; }
    public void setQueryPath(String queryPath) { this.queryPath = queryPath; }
    public String getQueryMethod() { return queryMethod; }
    public void setQueryMethod(String queryMethod) { this.queryMethod = queryMethod; }
    public String getCancelPath() { return cancelPath; }
    public void setCancelPath(String cancelPath) { this.cancelPath = cancelPath; }
    public String getCancelMethod() { return cancelMethod; }
    public void setCancelMethod(String cancelMethod) { this.cancelMethod = cancelMethod; }
    public String getExecutionMode() { return executionMode; }
    public void setExecutionMode(String executionMode) { this.executionMode = executionMode; }
    public String getRequestTemplateJson() { return requestTemplateJson; }
    public void setRequestTemplateJson(String requestTemplateJson) { this.requestTemplateJson = requestTemplateJson; }
    public String getResponseMappingJson() { return responseMappingJson; }
    public void setResponseMappingJson(String responseMappingJson) { this.responseMappingJson = responseMappingJson; }
    public String getExtraConfigJson() { return extraConfigJson; }
    public void setExtraConfigJson(String extraConfigJson) { this.extraConfigJson = extraConfigJson; }
    public Integer getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(Integer timeoutMs) { this.timeoutMs = timeoutMs; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
