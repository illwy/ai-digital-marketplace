package com.aidigital.marketplace.generation.infrastructure.entity;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("generation_model")
public class GenerationModelEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long providerId;
    private String code;
    private String name;
    private String mediaType;
    private String status;
    private Integer priceFen;
    private Integer maxPromptLength;
    private String defaultParamsJson;
    private String extraConfigJson;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getProviderId() { return providerId; }
    public void setProviderId(Long providerId) { this.providerId = providerId; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getMediaType() { return mediaType; }
    public void setMediaType(String mediaType) { this.mediaType = mediaType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getPriceFen() { return priceFen; }
    public void setPriceFen(Integer priceFen) { this.priceFen = priceFen; }
    public Integer getMaxPromptLength() { return maxPromptLength; }
    public void setMaxPromptLength(Integer maxPromptLength) { this.maxPromptLength = maxPromptLength; }
    public String getDefaultParamsJson() { return defaultParamsJson; }
    public void setDefaultParamsJson(String defaultParamsJson) { this.defaultParamsJson = defaultParamsJson; }
    public String getExtraConfigJson() { return extraConfigJson; }
    public void setExtraConfigJson(String extraConfigJson) { this.extraConfigJson = extraConfigJson; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}

