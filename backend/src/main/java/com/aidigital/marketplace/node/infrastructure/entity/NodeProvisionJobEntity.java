package com.aidigital.marketplace.node.infrastructure.entity;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("node_provision_job")
public class NodeProvisionJobEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    private Long userId;
    private Long productId;
    private String action;
    private String status;
    private Integer attempts;
    private LocalDateTime nextRunAt;
    private String lastError;
    private LocalDateTime targetExpiresAt;
    private Boolean entitlementApplied;
    private Long remoteClientId;
    private String remoteClientName;
    private String remoteLinksJson;
    private String remotePrimaryUri;
    private String subscriptionUrl;
    private String publicationStatus;
    private Long publicationVersion;
    private String leaseOwner;
    private String leaseToken;
    private LocalDateTime leaseUntil;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getAttempts() { return attempts; }
    public void setAttempts(Integer attempts) { this.attempts = attempts; }
    public LocalDateTime getNextRunAt() { return nextRunAt; }
    public void setNextRunAt(LocalDateTime nextRunAt) { this.nextRunAt = nextRunAt; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public LocalDateTime getTargetExpiresAt() { return targetExpiresAt; }
    public void setTargetExpiresAt(LocalDateTime targetExpiresAt) { this.targetExpiresAt = targetExpiresAt; }
    public Boolean getEntitlementApplied() { return entitlementApplied; }
    public void setEntitlementApplied(Boolean entitlementApplied) { this.entitlementApplied = entitlementApplied; }
    public Long getRemoteClientId() { return remoteClientId; }
    public void setRemoteClientId(Long remoteClientId) { this.remoteClientId = remoteClientId; }
    public String getRemoteClientName() { return remoteClientName; }
    public void setRemoteClientName(String remoteClientName) { this.remoteClientName = remoteClientName; }
    public String getRemoteLinksJson() { return remoteLinksJson; }
    public void setRemoteLinksJson(String remoteLinksJson) { this.remoteLinksJson = remoteLinksJson; }
    public String getRemotePrimaryUri() { return remotePrimaryUri; }
    public void setRemotePrimaryUri(String remotePrimaryUri) { this.remotePrimaryUri = remotePrimaryUri; }
    public String getSubscriptionUrl() { return subscriptionUrl; }
    public void setSubscriptionUrl(String subscriptionUrl) { this.subscriptionUrl = subscriptionUrl; }
    public String getPublicationStatus() { return publicationStatus; }
    public void setPublicationStatus(String publicationStatus) { this.publicationStatus = publicationStatus; }
    public Long getPublicationVersion() { return publicationVersion; }
    public void setPublicationVersion(Long publicationVersion) { this.publicationVersion = publicationVersion; }
    public String getLeaseOwner() { return leaseOwner; }
    public void setLeaseOwner(String leaseOwner) { this.leaseOwner = leaseOwner; }
    public String getLeaseToken() { return leaseToken; }
    public void setLeaseToken(String leaseToken) { this.leaseToken = leaseToken; }
    public LocalDateTime getLeaseUntil() { return leaseUntil; }
    public void setLeaseUntil(LocalDateTime leaseUntil) { this.leaseUntil = leaseUntil; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
