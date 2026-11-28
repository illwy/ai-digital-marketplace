package com.aidigital.marketplace.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;

import com.aidigital.marketplace.catalog.application.CatalogService;
import com.aidigital.marketplace.catalog.infrastructure.entity.ProductEntity;
import com.aidigital.marketplace.inventory.application.InventoryService;
import com.aidigital.marketplace.inventory.infrastructure.entity.InventoryEntity;
import com.aidigital.marketplace.node.application.NodePlanService;
import com.aidigital.marketplace.order.api.dto.OrderView;
import com.aidigital.marketplace.order.infrastructure.entity.OrderEntity;
import com.aidigital.marketplace.order.infrastructure.entity.OrderItemEntity;
import com.aidigital.marketplace.order.infrastructure.mapper.OrderItemMapper;
import com.aidigital.marketplace.order.infrastructure.mapper.OrderMapper;
import com.aidigital.marketplace.shared.web.ApiException;

@ExtendWith(MockitoExtension.class)
class OrderServiceCreateTest {

    @Mock
    private OrderMapper orderMapper;
    @Mock
    private OrderItemMapper orderItemMapper;
    @Mock
    private CatalogService catalogService;
    @Mock
    private InventoryService inventoryService;
    @Mock
    private NodePlanService nodePlanService;

    @InjectMocks
    private OrderService orderService;

    @Test
    void createRejectsExistingPendingWithoutInsert() {
        when(catalogService.requireOnSale(9L)).thenReturn(product(9L));
        when(orderMapper.lockPendingByUserAndProduct(8L, 9L)).thenReturn(pending(41L));

        assertThatThrownBy(() -> orderService.create(8L, 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getCode()).isEqualTo("ORDER_PENDING");
                    assertThat(api.getDetails()).isEqualTo(java.util.Map.of("orderId", 41L));
                });

        verify(orderMapper, never()).insert(any(OrderEntity.class));
        verify(inventoryService, never()).lockOne(any(), any());
    }

    @Test
    void createRenewalRejectsExistingPending() {
        when(catalogService.requireOnSale(9L)).thenReturn(product(9L));
        when(orderMapper.lockPendingByUserAndProduct(8L, 9L)).thenReturn(pending(42L));

        assertThatThrownBy(() -> orderService.createRenewal(8L, 9L))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("ORDER_PENDING");

        verify(orderMapper, never()).insert(any(OrderEntity.class));
        verify(inventoryService, never()).lockOne(any(), any());
    }

    @Test
    void uniqueConflictOnInsertMapsToPendingAndSkipsInventoryLock() {
        when(catalogService.requireOnSale(9L)).thenReturn(product(9L));
        when(orderMapper.lockPendingByUserAndProduct(8L, 9L)).thenReturn(null);
        when(orderMapper.insert(any(OrderEntity.class)))
                .thenThrow(new DuplicateKeyException(
                        "Duplicate entry '8-9' for key 'orders.uk_orders_pending_user_product'"));
        when(orderMapper.findPendingByUserAndProduct(8L, 9L)).thenReturn(pending(55L));

        assertThatThrownBy(() -> orderService.create(8L, 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getCode()).isEqualTo("ORDER_PENDING");
                    assertThat(api.getDetails()).isEqualTo(java.util.Map.of("orderId", 55L));
                });

        verify(orderItemMapper, never()).insert(any(OrderItemEntity.class));
        verify(inventoryService, never()).lockOne(any(), any());
    }

    @Test
    void uniqueConflictOnOrderNoIsNotConvertedToPending() {
        when(catalogService.requireOnSale(9L)).thenReturn(product(9L));
        when(orderMapper.lockPendingByUserAndProduct(8L, 9L)).thenReturn(null);
        DuplicateKeyException duplicateNo =
                new DuplicateKeyException("Duplicate entry 'ORD1' for key 'orders.uk_orders_no'");
        when(orderMapper.insert(any(OrderEntity.class))).thenThrow(duplicateNo);

        assertThatThrownBy(() -> orderService.create(8L, 9L)).isSameAs(duplicateNo);

        verify(inventoryService, never()).lockOne(any(), any());
        verify(orderMapper, never()).findPendingByUserAndProduct(any(), any());
    }

    @Test
    void sequentialSecondCreateIsRejectedLikeARepeatRequest() {
        when(catalogService.requireOnSale(9L)).thenReturn(product(9L));
        when(orderMapper.lockPendingByUserAndProduct(8L, 9L)).thenReturn(null, pending(70L));
        when(orderMapper.insert(any(OrderEntity.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, OrderEntity.class).setId(70L);
            return 1;
        });
        InventoryEntity locked = new InventoryEntity();
        locked.setId(3L);
        when(inventoryService.lockOne(9L, 70L)).thenReturn(locked);

        OrderView first = orderService.create(8L, 9L);
        assertThat(first.id()).isEqualTo(70L);
        assertThatThrownBy(() -> orderService.create(8L, 9L))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("ORDER_PENDING");

        verify(orderMapper).insert(any(OrderEntity.class));
        verify(inventoryService).lockOne(9L, 70L);
    }

    @Test
    void createSetsProductIdAndLocksInventory() {
        when(catalogService.requireOnSale(9L)).thenReturn(product(9L));
        when(orderMapper.lockPendingByUserAndProduct(8L, 9L)).thenReturn(null);
        when(orderMapper.insert(any(OrderEntity.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, OrderEntity.class).setId(88L);
            return 1;
        });
        InventoryEntity locked = new InventoryEntity();
        locked.setId(5L);
        when(inventoryService.lockOne(eq(9L), eq(88L))).thenReturn(locked);

        OrderView view = orderService.create(8L, 9L);

        ArgumentCaptor<OrderEntity> captor = ArgumentCaptor.forClass(OrderEntity.class);
        verify(orderMapper).insert(captor.capture());
        assertThat(captor.getValue().getProductId()).isEqualTo(9L);
        assertThat(captor.getValue().getPayStatus()).isEqualTo("PENDING");
        assertThat(view.inventoryId()).isEqualTo(5L);
        assertThat(view.productId()).isEqualTo(9L);
        verify(inventoryService).lockOne(9L, 88L);
    }

    @Test
    void createRenewalDoesNotLockInventory() {
        when(catalogService.requireOnSale(9L)).thenReturn(product(9L));
        when(orderMapper.lockPendingByUserAndProduct(8L, 9L)).thenReturn(null);
        when(orderMapper.insert(any(OrderEntity.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, OrderEntity.class).setId(91L);
            return 1;
        });

        OrderView view = orderService.createRenewal(8L, 9L);

        assertThat(view.id()).isEqualTo(91L);
        assertThat(view.inventoryId()).isNull();
        verify(inventoryService, never()).lockOne(any(), any());
        verify(orderMapper, never()).updateById(any(OrderEntity.class));
    }

    private static ProductEntity product(long id) {
        ProductEntity entity = new ProductEntity();
        entity.setId(id);
        entity.setName("激活码");
        entity.setPriceFen(100);
        entity.setDeliveryType("LICENSE");
        entity.setStatus("ON_SALE");
        return entity;
    }

    private static OrderEntity pending(long id) {
        OrderEntity entity = new OrderEntity();
        entity.setId(id);
        entity.setUserId(8L);
        entity.setProductId(9L);
        entity.setPayStatus("PENDING");
        return entity;
    }
}
