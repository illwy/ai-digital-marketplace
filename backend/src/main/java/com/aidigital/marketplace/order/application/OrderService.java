package com.aidigital.marketplace.order.application;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.aidigital.marketplace.catalog.application.CatalogService;
import com.aidigital.marketplace.catalog.infrastructure.entity.ProductEntity;
import com.aidigital.marketplace.inventory.application.InventoryService;
import com.aidigital.marketplace.inventory.infrastructure.entity.InventoryEntity;
import com.aidigital.marketplace.node.application.NodePlanService;
import com.aidigital.marketplace.node.infrastructure.entity.NodeProductPlanEntity;
import com.aidigital.marketplace.order.api.dto.OrderView;
import com.aidigital.marketplace.order.infrastructure.entity.OrderEntity;
import com.aidigital.marketplace.order.infrastructure.entity.OrderItemEntity;
import com.aidigital.marketplace.order.infrastructure.mapper.OrderItemMapper;
import com.aidigital.marketplace.order.infrastructure.mapper.OrderMapper;
import com.aidigital.marketplace.shared.application.BizNos;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.shared.web.ListResponse;
import com.aidigital.marketplace.shared.web.PageQuery;
import com.aidigital.marketplace.shared.web.Pagination;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

@Service
public class OrderService {

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final CatalogService catalogService;
    private final InventoryService inventoryService;
    private final NodePlanService nodePlanService;

    public OrderService(
            OrderMapper orderMapper,
            OrderItemMapper orderItemMapper,
            CatalogService catalogService,
            InventoryService inventoryService,
            NodePlanService nodePlanService) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.catalogService = catalogService;
        this.inventoryService = inventoryService;
        this.nodePlanService = nodePlanService;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderView create(Long userId, Long productId) {
        return create(userId, productId, true);
    }

    /**
     * Renewal orders reuse the product plan but must not consume sale stock.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderView createRenewal(Long userId, Long productId) {
        return create(userId, productId, false);
    }

    private OrderView create(Long userId, Long productId, boolean lockInventory) {
        ProductEntity product = catalogService.requireOnSale(productId);
        OrderEntity pending = orderMapper.lockPendingByUserAndProduct(userId, productId);
        if (pending != null) {
            throw pendingConflict(pending);
        }
        boolean nodeProduct = "NODE_SUBSCRIPTION".equals(product.getDeliveryType());
        NodeProductPlanEntity nodePlan = nodeProduct ? nodePlanService.requireEnabled(productId) : null;
        LocalDateTime now = LocalDateTime.now();
        OrderEntity order = new OrderEntity();
        order.setOrderNo(BizNos.next("ORD"));
        order.setUserId(userId);
        order.setProductId(product.getId());
        order.setAmountFen(product.getPriceFen());
        order.setPayStatus("PENDING");
        order.setDeliveryStatus("WAITING");
        order.setAftersaleStatus("NONE");
        order.setExpireAt(now.plusMinutes(15));
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        insertPendingOrder(order);

        OrderItemEntity item = new OrderItemEntity();
        item.setOrderId(order.getId());
        item.setProductId(product.getId());
        item.setProductName(product.getName());
        item.setPriceFen(product.getPriceFen());
        item.setQuantity(1);
        item.setDeliveryType(product.getDeliveryType());
        if (nodePlan != null) {
            item.setNodeDurationDays(nodePlan.getDurationDays());
            item.setNodeTrafficBytes(nodePlan.getTrafficBytes());
            item.setNodeDeviceLimit(nodePlan.getDeviceLimit());
            item.setNodeApiBaseUrl(nodePlan.getApiBaseUrl());
            item.setNodeWebPath(nodePlan.getWebPath());
            item.setNodeInboundIdsJson(nodePlan.getInboundIdsJson());
            item.setNodeRegion(nodePlan.getRegion());
        }
        orderItemMapper.insert(item);

        if (lockInventory) {
            InventoryEntity locked = inventoryService.lockOne(productId, order.getId());
            order.setInventoryId(locked.getId());
            order.setUpdatedAt(LocalDateTime.now());
            orderMapper.updateById(order);
        }
        return toView(order, item);
    }

    private void insertPendingOrder(OrderEntity order) {
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException ex) {
            if (!causedByUnique(ex, "uk_orders_pending_user_product")) {
                throw ex;
            }
            throw pendingConflict(
                    orderMapper.findPendingByUserAndProduct(order.getUserId(), order.getProductId()));
        }
    }

    private static ApiException pendingConflict(OrderEntity pending) {
        if (pending == null || pending.getId() == null) {
            return new ApiException(HttpStatus.CONFLICT, "ORDER_PENDING", "该商品已有未支付订单");
        }
        return new ApiException(
                HttpStatus.CONFLICT,
                "ORDER_PENDING",
                "该商品已有未支付订单",
                Map.of("orderId", pending.getId()));
    }

    private static boolean causedByUnique(DuplicateKeyException ex, String constraint) {
        Throwable cause = ex.getMostSpecificCause();
        String message = cause == null ? ex.getMessage() : cause.getMessage();
        return message != null && message.contains(constraint);
    }

    public boolean isNodeSubscription(OrderEntity order) {
        OrderItemEntity item = requireItem(order.getId());
        if (item.getDeliveryType() != null && !item.getDeliveryType().isBlank()) {
            return "NODE_SUBSCRIPTION".equals(item.getDeliveryType());
        }
        ProductEntity product = catalogService.requireAny(item.getProductId());
        return "NODE_SUBSCRIPTION".equals(product.getDeliveryType());
    }

    public ListResponse<OrderView> listMine(Long userId, int page, int pageSize) {
        return list(userId, null, null, null, page, pageSize);
    }

    public ListResponse<OrderView> listAdmin(
            String payStatus, String deliveryStatus, String orderNo, int page, int pageSize) {
        return list(null, payStatus, deliveryStatus, orderNo, page, pageSize);
    }

    public OrderView getMine(Long userId, Long id) {
        OrderEntity order = require(id);
        if (!order.getUserId().equals(userId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        return toView(order, requireItem(order.getId()));
    }

    public OrderView getAdmin(Long id) {
        OrderEntity order = require(id);
        return toView(order, requireItem(order.getId()));
    }

    public OrderEntity require(Long id) {
        OrderEntity order = orderMapper.selectById(id);
        if (order == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        return order;
    }

    public OrderEntity lockById(Long id) {
        OrderEntity order = orderMapper.selectByIdForUpdate(id);
        if (order == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        return order;
    }

    @Transactional
    public OrderView cancel(Long id, Long actorUserId, boolean admin, String terminalStatus) {
        OrderEntity order = lockById(id);
        if (!admin && !order.getUserId().equals(actorUserId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        if (!"PENDING".equals(order.getPayStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_PENDING", "只能关闭未支付订单");
        }
        if (orderMapper.casPayStatus(id, "PENDING", terminalStatus) != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_PENDING", "只能关闭未支付订单");
        }
        if (order.getInventoryId() != null) {
            inventoryService.release(order.getInventoryId(), order.getId());
        }
        return toView(require(id), requireItem(id));
    }

    @Transactional
    public boolean markPaidFromPending(Long orderId, String deliveryStatus) {
        LocalDateTime paidAt = LocalDateTime.now();
        return orderMapper.casMarkPaid(orderId, "PENDING", "PAID", deliveryStatus, paidAt) == 1;
    }

    @Transactional
    public void markDelivered(Long orderId, String deliveryStatus) {
        orderMapper.casDeliveryStatus(orderId, deliveryStatus);
    }

    @Transactional
    public void markPaidAndDeliver(OrderEntity order, String deliveryStatus) {
        if (!markPaidFromPending(order.getId(), deliveryStatus)) {
            markDelivered(order.getId(), deliveryStatus);
        }
    }

    @Transactional
    public void markAftersaleOpen(Long orderId) {
        OrderEntity order = require(orderId);
        order.setAftersaleStatus("OPEN");
        order.setUpdatedAt(LocalDateTime.now());
        orderMapper.updateById(order);
    }

    @Transactional
    public void markAftersaleClosed(Long orderId) {
        OrderEntity order = require(orderId);
        order.setAftersaleStatus("CLOSED");
        order.setUpdatedAt(LocalDateTime.now());
        orderMapper.updateById(order);
    }

    @Scheduled(fixedDelay = 15000)
    @Transactional
    public void expireDueOrders() {
        List<OrderEntity> due = orderMapper.selectList(new LambdaQueryWrapper<OrderEntity>()
                .eq(OrderEntity::getPayStatus, "PENDING")
                .lt(OrderEntity::getExpireAt, LocalDateTime.now()));
        for (OrderEntity order : due) {
            if (orderMapper.casPayStatus(order.getId(), "PENDING", "EXPIRED") != 1) {
                continue;
            }
            if (order.getInventoryId() != null) {
                inventoryService.release(order.getInventoryId(), order.getId());
            }
        }
    }

    private ListResponse<OrderView> list(
            Long userId, String payStatus, String deliveryStatus, String orderNo, int page, int pageSize) {
        String normalizedOrderNo = orderNo == null ? "" : orderNo.trim();
        Page<OrderEntity> mp = PageQuery.of(page, pageSize);
        LambdaQueryWrapper<OrderEntity> query = new LambdaQueryWrapper<OrderEntity>()
                .eq(userId != null, OrderEntity::getUserId, userId)
                .eq(payStatus != null && !payStatus.isBlank(), OrderEntity::getPayStatus, payStatus)
                .eq(deliveryStatus != null && !deliveryStatus.isBlank(), OrderEntity::getDeliveryStatus, deliveryStatus)
                .eq(!normalizedOrderNo.isEmpty(), OrderEntity::getOrderNo, normalizedOrderNo)
                .orderByDesc(OrderEntity::getId);
        Page<OrderEntity> result = orderMapper.selectPage(mp, query);
        List<OrderView> items = result.getRecords().stream()
                .map(order -> toView(order, requireItem(order.getId())))
                .toList();
        return new ListResponse<>(
                items, Pagination.of((int) result.getCurrent(), (int) result.getSize(), result.getTotal()));
    }

    private OrderItemEntity requireItem(Long orderId) {
        OrderItemEntity item = orderItemMapper.selectOne(
                new LambdaQueryWrapper<OrderItemEntity>().eq(OrderItemEntity::getOrderId, orderId));
        if (item == null) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "ORDER_ITEM_MISSING", "订单快照缺失");
        }
        return item;
    }

    private OrderView toView(OrderEntity order, OrderItemEntity item) {
        return new OrderView(
                order.getId(),
                order.getOrderNo(),
                order.getUserId(),
                order.getAmountFen(),
                order.getPayStatus(),
                order.getDeliveryStatus(),
                order.getAftersaleStatus(),
                order.getInventoryId(),
                item.getProductId(),
                item.getProductName(),
                order.getExpireAt(),
                order.getPaidAt(),
                order.getCreatedAt());
    }
}
