package com.aidigital.marketplace.node.application;

import org.springframework.http.HttpStatus;

import com.aidigital.marketplace.node.infrastructure.entity.NodeProductPlanEntity;
import com.aidigital.marketplace.node.infrastructure.entity.NodeSubscriptionEntity;
import com.aidigital.marketplace.order.infrastructure.entity.OrderItemEntity;
import com.aidigital.marketplace.shared.web.ApiException;

/**
 * Compatibility for node-plan snapshots. Complete snapshots are self-contained.
 * Incomplete or legacy NULL snapshots fail closed instead of using the current plan.
 */
public final class NodePlanSnapshot {

    private NodePlanSnapshot() {}

    public static boolean isComplete(OrderItemEntity item) {
        return item != null
                && item.getNodeDurationDays() != null
                && item.getNodeTrafficBytes() != null
                && item.getNodeDeviceLimit() != null
                && hasText(item.getNodeApiBaseUrl())
                && hasText(item.getNodeWebPath())
                && hasText(item.getNodeInboundIdsJson());
    }

    public static boolean isAbsent(OrderItemEntity item) {
        return item == null || (
                item.getNodeDurationDays() == null
                        && item.getNodeTrafficBytes() == null
                        && item.getNodeDeviceLimit() == null
                        && !hasText(item.getNodeApiBaseUrl())
                        && !hasText(item.getNodeWebPath())
                        && !hasText(item.getNodeInboundIdsJson()));
    }

    public static boolean hasControlPlane(NodeSubscriptionEntity subscription) {
        return subscription != null
                && hasText(subscription.getApiBaseUrl())
                && hasText(subscription.getWebPath());
    }

    public static NodeProductPlanEntity requireFromOrderItem(Long productId, OrderItemEntity item) {
        if (isComplete(item)) {
            return fromOrderItem(productId, item);
        }
        if (isAbsent(item)) {
            throw new ApiException(HttpStatus.CONFLICT, "NODE_PLAN_SNAPSHOT_MISSING",
                    "历史订单缺少节点套餐快照，已停止自动套用当前套餐");
        }
        throw new ApiException(HttpStatus.CONFLICT, "NODE_PLAN_SNAPSHOT_INCOMPLETE",
                "订单节点套餐快照不完整，已停止自动套用当前套餐");
    }

    public static NodeProductPlanEntity fromOrderItem(Long productId, OrderItemEntity item) {
        NodeProductPlanEntity snapshot = new NodeProductPlanEntity();
        snapshot.setProductId(productId);
        snapshot.setApiBaseUrl(item.getNodeApiBaseUrl());
        snapshot.setWebPath(item.getNodeWebPath());
        snapshot.setInboundIdsJson(item.getNodeInboundIdsJson());
        snapshot.setTrafficBytes(item.getNodeTrafficBytes());
        snapshot.setDurationDays(item.getNodeDurationDays());
        snapshot.setDeviceLimit(item.getNodeDeviceLimit());
        snapshot.setRegion(item.getNodeRegion());
        snapshot.setEnabled(true);
        return snapshot;
    }

    public static NodeProductPlanEntity requireControlPlane(NodeSubscriptionEntity subscription) {
        if (!hasControlPlane(subscription)) {
            throw new ApiException(HttpStatus.CONFLICT, "NODE_CONTROL_PLANE_SNAPSHOT_MISSING",
                    "订阅缺少控制面快照，已停止对当前套餐控制面操作");
        }
        NodeProductPlanEntity snapshot = new NodeProductPlanEntity();
        snapshot.setProductId(subscription.getProductId());
        snapshot.setApiBaseUrl(subscription.getApiBaseUrl());
        snapshot.setWebPath(subscription.getWebPath());
        snapshot.setInboundIdsJson(subscription.getInboundIdsJson());
        snapshot.setTrafficBytes(subscription.getTrafficBytes());
        snapshot.setDeviceLimit(subscription.getDeviceLimit());
        snapshot.setRegion(subscription.getRegion());
        snapshot.setEnabled(true);
        return snapshot;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
