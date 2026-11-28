package com.aidigital.marketplace.payment.infrastructure.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import com.aidigital.marketplace.payment.infrastructure.entity.PaymentEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

@Mapper
public interface PaymentMapper extends BaseMapper<PaymentEntity> {

    @Update(
            """
            UPDATE payment
            SET status = #{toStatus},
                channel_trade_no = #{tradeNo},
                notify_raw = #{notifyRaw},
                updated_at = NOW(3)
            WHERE id = #{id} AND status = #{fromStatus}
            """)
    int casStatus(
            @Param("id") Long id,
            @Param("fromStatus") String fromStatus,
            @Param("toStatus") String toStatus,
            @Param("tradeNo") String tradeNo,
            @Param("notifyRaw") String notifyRaw);
}
