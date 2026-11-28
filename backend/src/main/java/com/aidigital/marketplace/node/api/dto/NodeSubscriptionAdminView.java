package com.aidigital.marketplace.node.api.dto;

import java.time.LocalDateTime;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;

public record NodeSubscriptionAdminView(
        Long id, Long userId, Long productId, String username, String clientName,
        String region, LocalDateTime expiresAt, String subscriptionUrl, String status) {
    public static NodeSubscriptionAdminView from(NodeSubscriptionEntity entity, String username) {
        return new NodeSubscriptionAdminView(entity.getId(), entity.getUserId(), entity.getProductId(),
                username != null ? username : "用户 #" + entity.getUserId(), entity.getClientName(),
                entity.getRegion(), entity.getExpiresAt(),
                entity.getSubscriptionUrl(), entity.getStatus());
    }
}
