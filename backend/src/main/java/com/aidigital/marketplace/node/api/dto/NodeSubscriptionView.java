package com.aidigital.marketplace.node.api.dto;

import java.time.LocalDateTime;

import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;

public record NodeSubscriptionView(
        Long id,
        Long productId,
        String clientName,
        Long trafficBytes,
        Integer deviceLimit,
        String region,
        LocalDateTime expiresAt,
        String subscriptionUrl,
        String clashConfig,
        String status,
        Long usedBytes,
        Long uploadBytes,
        Long downloadBytes) {

    public static NodeSubscriptionView from(NodeSubscriptionEntity entity) {
        return from(entity, null, null);
    }

    public static NodeSubscriptionView from(
            NodeSubscriptionEntity entity, Long uploadBytes, Long downloadBytes) {
        return new NodeSubscriptionView(
                entity.getId(),
                entity.getProductId(),
                entity.getClientName(),
                entity.getTrafficBytes(),
                entity.getDeviceLimit(),
                entity.getRegion(),
                entity.getExpiresAt(),
                entity.getSubscriptionUrl(),
                entity.getClashConfig(),
                entity.getStatus(),
                uploadBytes == null || downloadBytes == null ? null : uploadBytes + downloadBytes,
                uploadBytes,
                downloadBytes);
    }
}
