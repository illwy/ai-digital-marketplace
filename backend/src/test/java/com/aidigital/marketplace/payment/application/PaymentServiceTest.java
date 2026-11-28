package com.aidigital.marketplace.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import com.aidigital.marketplace.delivery.application.DeliveryService;
import com.aidigital.marketplace.inventory.application.InventoryService;
import com.aidigital.marketplace.node.application.NodeProvisioningService;
import com.aidigital.marketplace.order.application.OrderService;
import com.aidigital.marketplace.order.infrastructure.entity.OrderEntity;
import com.aidigital.marketplace.payment.infrastructure.entity.PaymentEntity;
import com.aidigital.marketplace.payment.infrastructure.mapper.PaymentMapper;
import com.aidigital.marketplace.wallet.application.WalletService;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock private PaymentMapper paymentMapper;
    @Mock private OrderService orderService;
    @Mock private WalletService walletService;
    @Mock private InventoryService inventoryService;
    @Mock private DeliveryService deliveryService;
    @Mock private AlipayGateway alipayGateway;
    @Mock private NodeProvisioningService nodeProvisioningService;
    @Mock private PlatformTransactionManager transactionManager;

    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentService(
                paymentMapper, orderService, walletService, inventoryService, deliveryService,
                alipayGateway, nodeProvisioningService, false, transactionManager);
    }

    @Test
    void confirmPaidMarksLatePaymentForExpiredOrder() {
        PaymentEntity payment = payment(3L, 9L, "PENDING");
        OrderEntity order = order(9L, "EXPIRED");
        when(paymentMapper.selectById(3L)).thenReturn(payment);
        when(orderService.lockById(9L)).thenReturn(order);
        when(paymentMapper.casStatus(eq(3L), eq("PENDING"), eq(PaymentService.NEEDS_COMPENSATION), any(), any()))
                .thenReturn(1);

        paymentService.confirmPaid(3L, "trade-1", "notify");

        verify(paymentMapper).casStatus(eq(3L), eq("PENDING"), eq(PaymentService.NEEDS_COMPENSATION), eq("trade-1"), any());
        verify(orderService, never()).markPaidFromPending(any(), any());
        verify(nodeProvisioningService, never()).enqueuePaidOrder(any());
    }

    @Test
    void confirmPaidMarksDuplicateWhenOrderAlreadyPaid() {
        PaymentEntity payment = payment(4L, 9L, "PENDING");
        OrderEntity order = order(9L, "PAID");
        when(paymentMapper.selectById(4L)).thenReturn(payment);
        when(orderService.lockById(9L)).thenReturn(order);
        when(paymentMapper.casStatus(eq(4L), eq("PENDING"), eq(PaymentService.NEEDS_COMPENSATION), any(), any()))
                .thenReturn(1);

        paymentService.confirmPaid(4L, "trade-2", "notify");

        verify(paymentMapper).casStatus(eq(4L), eq("PENDING"), eq(PaymentService.NEEDS_COMPENSATION), eq("trade-2"), any());
        verify(orderService, never()).markPaidFromPending(any(), any());
    }

    @Test
    void confirmPaidFulfillsPendingOrderOnce() {
        PaymentEntity payment = payment(5L, 9L, "PENDING");
        OrderEntity order = order(9L, "PENDING");
        order.setInventoryId(11L);
        order.setUserId(2L);
        when(paymentMapper.selectById(5L)).thenReturn(payment);
        when(orderService.lockById(9L)).thenReturn(order);
        when(paymentMapper.casStatus(eq(5L), eq("PENDING"), eq("SUCCESS"), any(), any())).thenReturn(1);
        when(orderService.isNodeSubscription(order)).thenReturn(false);
        when(orderService.markPaidFromPending(9L, "DELIVERED")).thenReturn(true);
        when(orderService.require(9L)).thenReturn(order);
        when(inventoryService.markSold(11L, 9L)).thenReturn(true);

        paymentService.confirmPaid(5L, "trade-3", "notify");

        verify(orderService).markPaidFromPending(9L, "DELIVERED");
        verify(inventoryService).markSold(11L, 9L);
    }

    private static PaymentEntity payment(long id, long orderId, String status) {
        PaymentEntity entity = new PaymentEntity();
        entity.setId(id);
        entity.setOrderId(orderId);
        entity.setPaymentNo("PAY-" + id);
        entity.setStatus(status);
        entity.setAmountFen(100);
        return entity;
    }

    private static OrderEntity order(long id, String payStatus) {
        OrderEntity entity = new OrderEntity();
        entity.setId(id);
        entity.setPayStatus(payStatus);
        entity.setUserId(2L);
        return entity;
    }
}
