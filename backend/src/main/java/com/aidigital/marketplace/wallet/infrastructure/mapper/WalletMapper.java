package com.aidigital.marketplace.wallet.infrastructure.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Select;

import com.aidigital.marketplace.wallet.infrastructure.entity.WalletEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

@Mapper
public interface WalletMapper extends BaseMapper<WalletEntity> {

    @Select("SELECT id, user_id, balance_fen, updated_at FROM wallet WHERE user_id = #{userId} FOR UPDATE")
    WalletEntity lockByUserId(@Param("userId") Long userId);

    @Update(
            """
            UPDATE wallet
            SET balance_fen = balance_fen - #{amountFen}, updated_at = NOW(3)
            WHERE user_id = #{userId} AND balance_fen >= #{amountFen}
            """)
    int debit(@Param("userId") Long userId, @Param("amountFen") int amountFen);

    @Update(
            """
            UPDATE wallet
            SET balance_fen = balance_fen + #{amountFen}, updated_at = NOW(3)
            WHERE user_id = #{userId}
            """)
    int credit(@Param("userId") Long userId, @Param("amountFen") int amountFen);
}
