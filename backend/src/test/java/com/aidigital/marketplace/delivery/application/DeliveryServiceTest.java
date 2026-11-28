package com.aidigital.marketplace.delivery.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.aidigital.marketplace.delivery.api.dto.DeliveryView;
import com.aidigital.marketplace.delivery.infrastructure.entity.DeliveryEntity;
import com.aidigital.marketplace.delivery.infrastructure.mapper.DeliveryMapper;
import com.aidigital.marketplace.inventory.infrastructure.entity.InventoryEntity;
import com.aidigital.marketplace.inventory.infrastructure.mapper.InventoryMapper;
import com.aidigital.marketplace.order.infrastructure.entity.OrderEntity;
import com.aidigital.marketplace.order.infrastructure.entity.OrderItemEntity;
import com.aidigital.marketplace.order.infrastructure.mapper.OrderItemMapper;
import com.aidigital.marketplace.order.infrastructure.mapper.OrderMapper;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.shared.web.ContentMasker;
import com.aidigital.marketplace.shared.web.ListResponse;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

@ExtendWith(MockitoExtension.class)
class DeliveryServiceTest {

    private static final String SECRET = "SECRET-CODE-123";

    @Mock
    private DeliveryMapper deliveryMapper;

    @Mock
    private InventoryMapper inventoryMapper;

    @Mock
    private OrderMapper orderMapper;

    @Mock
    private OrderItemMapper orderItemMapper;

    @InjectMocks
    private DeliveryService deliveryService;

    @Test
    void listAdminMasksContent() {
        stubList(delivery(1L, 10L, 7L, 99L));

        ListResponse<DeliveryView> result = deliveryService.listAdmin(null, 1, 20);

        assertThat(result.data()).hasSize(1);
        assertThat(result.data().get(0).content()).isEqualTo(ContentMasker.mask(SECRET));
        assertThat(result.data().get(0).content()).isNotEqualTo(SECRET);
    }

    @Test
    void listMineReturnsPlaintext() {
        stubList(delivery(1L, 10L, 7L, 99L));

        ListResponse<DeliveryView> result = deliveryService.listMine(99L, null, 1, 20);

        assertThat(result.data()).hasSize(1);
        assertThat(result.data().get(0).content()).isEqualTo(SECRET);
    }

    @Test
    void getMineReturnsPlaintextForOwner() {
        DeliveryEntity record = delivery(1L, 10L, 7L, 99L);
        when(deliveryMapper.selectById(1L)).thenReturn(record);
        stubViewLookups(record);

        DeliveryView view = deliveryService.getMine(99L, 1L);

        assertThat(view.content()).isEqualTo(SECRET);
    }

    @Test
    void getMineHidesOtherUsers() {
        when(deliveryMapper.selectById(1L)).thenReturn(delivery(1L, 10L, 7L, 99L));

        assertThatThrownBy(() -> deliveryService.getMine(2L, 1L))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("DELIVERY_NOT_FOUND");
    }

    private void stubList(DeliveryEntity record) {
        when(deliveryMapper.selectPage(any(), any())).thenAnswer(invocation -> {
            Page<DeliveryEntity> page = invocation.getArgument(0);
            page.setRecords(List.of(record));
            page.setTotal(1);
            return page;
        });
        stubViewLookups(record);
    }

    private void stubViewLookups(DeliveryEntity record) {
        InventoryEntity inventory = new InventoryEntity();
        inventory.setId(record.getInventoryId());
        inventory.setContent(SECRET);
        when(inventoryMapper.selectById(record.getInventoryId())).thenReturn(inventory);

        OrderEntity order = new OrderEntity();
        order.setId(record.getOrderId());
        order.setOrderNo("NO-1");
        when(orderMapper.selectById(record.getOrderId())).thenReturn(order);

        OrderItemEntity item = new OrderItemEntity();
        item.setOrderId(record.getOrderId());
        item.setProductName("demo");
        when(orderItemMapper.selectOne(any())).thenReturn(item);
    }

    private static DeliveryEntity delivery(Long id, Long orderId, Long inventoryId, Long userId) {
        DeliveryEntity record = new DeliveryEntity();
        record.setId(id);
        record.setOrderId(orderId);
        record.setInventoryId(inventoryId);
        record.setUserId(userId);
        record.setStatus("DELIVERED");
        record.setDeliveredAt(LocalDateTime.now());
        return record;
    }
}
