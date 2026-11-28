package com.aidigital.marketplace.aftersale.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.aidigital.marketplace.aftersale.api.dto.AfterSaleView;
import com.aidigital.marketplace.aftersale.infrastructure.entity.AfterSaleEntity;
import com.aidigital.marketplace.aftersale.infrastructure.mapper.AfterSaleMapper;
import com.aidigital.marketplace.order.api.dto.OrderView;
import com.aidigital.marketplace.order.application.OrderService;
import com.aidigital.marketplace.order.infrastructure.entity.OrderEntity;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.shared.web.ListResponse;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

@ExtendWith(MockitoExtension.class)
class AfterSaleServiceTest {

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, AfterSaleEntity.class);
    }

    @Mock
    private AfterSaleMapper afterSaleMapper;

    @Mock
    private OrderService orderService;

    private AfterSaleService afterSaleService;

    @BeforeEach
    void setUp() {
        afterSaleService = new AfterSaleService(afterSaleMapper, orderService);
    }

    @Test
    void createRejectsOtherUsersOrder() {
        OrderEntity order = order(10L, 1L, "PAID");
        when(orderService.require(10L)).thenReturn(order);

        assertThatThrownBy(() -> afterSaleService.create(2L, 10L, "无法兑换"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.getCode()).isEqualTo("ORDER_NOT_FOUND");
                });
        verify(afterSaleMapper, never()).insert(any(AfterSaleEntity.class));
    }

    @Test
    void createRejectsUnpaidOrder() {
        OrderEntity order = order(10L, 1L, "PENDING");
        when(orderService.require(10L)).thenReturn(order);

        assertThatThrownBy(() -> afterSaleService.create(1L, 10L, "未支付测试"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getCode()).isEqualTo("ORDER_NOT_PAID");
                });
        verify(afterSaleMapper, never()).insert(any(AfterSaleEntity.class));
    }

    @Test
    void createRejectsWhenOpenOrProcessingTicketExists() {
        OrderEntity order = order(10L, 1L, "PAID");
        when(orderService.require(10L)).thenReturn(order);
        AfterSaleEntity existing = new AfterSaleEntity();
        existing.setId(7L);
        existing.setStatus("PROCESSING");
        when(afterSaleMapper.selectOne(any())).thenReturn(existing);

        assertThatThrownBy(() -> afterSaleService.create(1L, 10L, "重复售后"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getCode()).isEqualTo("AFTERSALE_OPEN");
                });
        verify(afterSaleMapper, never()).insert(any(AfterSaleEntity.class));
    }

    @Test
    void createInsertsOpenTicketAndMarksOrderAftersaleOpen() {
        OrderEntity order = order(10L, 1L, "PAID");
        when(orderService.require(10L)).thenReturn(order);
        when(afterSaleMapper.selectOne(any())).thenReturn(null);
        when(orderService.getAdmin(10L)).thenReturn(orderView(10L, "ORD202611280001", "Pro Plan"));

        AfterSaleView view = afterSaleService.create(1L, 10L, "卡密无效");

        ArgumentCaptor<AfterSaleEntity> captor = ArgumentCaptor.forClass(AfterSaleEntity.class);
        verify(afterSaleMapper).insert(captor.capture());
        assertThat(captor.getValue().getOrderId()).isEqualTo(10L);
        assertThat(captor.getValue().getUserId()).isEqualTo(1L);
        assertThat(captor.getValue().getStatus()).isEqualTo("OPEN");
        assertThat(captor.getValue().getReason()).isEqualTo("卡密无效");
        verify(orderService).markAftersaleOpen(10L);
        assertThat(view.orderNo()).isEqualTo("ORD202611280001");
        assertThat(view.productName()).isEqualTo("Pro Plan");
        assertThat(view.status()).isEqualTo("OPEN");
        assertThat(view.reason()).isEqualTo("卡密无效");
    }

    @Test
    void handleRejectsMissingTicket() {
        when(afterSaleMapper.selectById(99L)).thenReturn(null);

        assertThatThrownBy(() -> afterSaleService.handle(99L, "CLOSED", "done"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.getCode()).isEqualTo("AFTERSALE_NOT_FOUND");
                });
        verify(orderService, never()).markAftersaleClosed(any());
    }

    @Test
    void handleProcessingUpdatesTicketWithoutClosingOrder() {
        AfterSaleEntity ticket = new AfterSaleEntity();
        ticket.setId(5L);
        ticket.setOrderId(10L);
        ticket.setUserId(1L);
        ticket.setStatus("OPEN");
        when(afterSaleMapper.selectById(5L)).thenReturn(ticket);
        when(orderService.getAdmin(10L)).thenReturn(orderView(10L, "ORD202611280001", "Pro Plan"));

        AfterSaleView view = afterSaleService.handle(5L, "PROCESSING", "核实中");

        verify(afterSaleMapper).updateById(ticket);
        verify(orderService, never()).markAftersaleClosed(any());
        assertThat(view.status()).isEqualTo("PROCESSING");
        assertThat(view.adminReply()).isEqualTo("核实中");
    }

    @Test
    void handleClosedUpdatesTicketAndMarksOrderAftersaleClosed() {
        AfterSaleEntity ticket = new AfterSaleEntity();
        ticket.setId(5L);
        ticket.setOrderId(10L);
        ticket.setUserId(1L);
        ticket.setStatus("PROCESSING");
        when(afterSaleMapper.selectById(5L)).thenReturn(ticket);
        when(orderService.getAdmin(10L)).thenReturn(orderView(10L, "ORD202611280001", "Pro Plan"));

        AfterSaleView view = afterSaleService.handle(5L, "CLOSED", "已补发卡密");

        verify(afterSaleMapper).updateById(ticket);
        verify(orderService).markAftersaleClosed(10L);
        assertThat(view.status()).isEqualTo("CLOSED");
        assertThat(view.adminReply()).isEqualTo("已补发卡密");
    }

    @Test
    void listAdminOpenActiveFiltersOpenAndProcessingStatuses() {
        AfterSaleEntity openTicket = new AfterSaleEntity();
        openTicket.setId(1L);
        openTicket.setOrderId(10L);
        openTicket.setUserId(1L);
        openTicket.setStatus("OPEN");
        openTicket.setReason("r1");

        Page<AfterSaleEntity> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(openTicket));
        when(afterSaleMapper.selectPage(any(), any())).thenReturn(page);
        when(orderService.getAdmin(10L)).thenReturn(orderView(10L, "ORD1", "Product A"));

        ListResponse<AfterSaleView> response = afterSaleService.listAdmin("OPEN_ACTIVE", 1, 10);

        ArgumentCaptor<LambdaQueryWrapper<AfterSaleEntity>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(afterSaleMapper).selectPage(any(), queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment()).contains("status").containsIgnoringCase("IN");
        assertThat(queryCaptor.getValue().getParamNameValuePairs().values())
                .contains("OPEN", "PROCESSING");
        assertThat(response.data()).hasSize(1);
        assertThat(response.data().get(0).orderNo()).isEqualTo("ORD1");
    }

    private static OrderEntity order(long id, long userId, String payStatus) {
        OrderEntity entity = new OrderEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setPayStatus(payStatus);
        return entity;
    }

    private static OrderView orderView(long id, String orderNo, String productName) {
        return new OrderView(
                id,
                orderNo,
                1L,
                1990,
                "PAID",
                "DELIVERED",
                "OPEN",
                5L,
                8L,
                productName,
                LocalDateTime.now().plusMinutes(15),
                LocalDateTime.now(),
                LocalDateTime.now());
    }
}
