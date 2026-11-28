package com.aidigital.marketplace.order.infrastructure.mapper;

import java.time.LocalDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.aidigital.marketplace.order.infrastructure.entity.OrderEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

@Mapper
public interface OrderMapper extends BaseMapper<OrderEntity> {

    @Select(
            """
            SELECT * FROM orders
            WHERE user_id = #{userId}
              AND pending_product_id = #{productId}
            """)
    OrderEntity findPendingByUserAndProduct(@Param("userId") Long userId, @Param("productId") Long productId);

    @Select(
            """
            SELECT * FROM orders
            WHERE user_id = #{userId}
              AND pending_product_id = #{productId}
            FOR UPDATE
            """)
    OrderEntity lockPendingByUserAndProduct(@Param("userId") Long userId, @Param("productId") Long productId);

    @Select("SELECT * FROM orders WHERE id = #{id} FOR UPDATE")
    OrderEntity selectByIdForUpdate(@Param("id") Long id);

    @Update(
            """
            UPDATE orders
            SET pay_status = #{toStatus}, updated_at = NOW(3)
            WHERE id = #{id} AND pay_status = #{fromStatus}
            """)
    int casPayStatus(
            @Param("id") Long id, @Param("fromStatus") String fromStatus, @Param("toStatus") String toStatus);

    @Update(
            """
            UPDATE orders
            SET pay_status = #{payStatus},
                delivery_status = #{deliveryStatus},
                paid_at = #{paidAt},
                updated_at = NOW(3)
            WHERE id = #{id} AND pay_status = #{fromPayStatus}
            """)
    int casMarkPaid(
            @Param("id") Long id,
            @Param("fromPayStatus") String fromPayStatus,
            @Param("payStatus") String payStatus,
            @Param("deliveryStatus") String deliveryStatus,
            @Param("paidAt") LocalDateTime paidAt);

    @Update(
            """
            UPDATE orders
            SET delivery_status = #{deliveryStatus}, updated_at = NOW(3)
            WHERE id = #{id} AND pay_status = 'PAID'
            """)
    int casDeliveryStatus(@Param("id") Long id, @Param("deliveryStatus") String deliveryStatus);
}
