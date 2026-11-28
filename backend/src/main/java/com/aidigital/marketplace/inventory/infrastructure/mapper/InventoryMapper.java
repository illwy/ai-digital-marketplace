package com.aidigital.marketplace.inventory.infrastructure.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.aidigital.marketplace.inventory.infrastructure.entity.InventoryEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

@Mapper
public interface InventoryMapper extends BaseMapper<InventoryEntity> {

    @Select(
            """
            SELECT * FROM virtual_inventory
            WHERE product_id = #{productId} AND status = 'AVAILABLE'
            ORDER BY id ASC
            LIMIT 1
            FOR UPDATE
            """)
    InventoryEntity selectOneAvailableForUpdate(@Param("productId") Long productId);

    @Update(
            """
            UPDATE virtual_inventory AS item
            LEFT JOIN virtual_inventory AS peer
                ON peer.product_id = item.product_id
                AND peer.id <> item.id
                AND peer.status IN ('AVAILABLE', 'LOCKED', 'SOLD')
                AND LOWER(SHA2(TRIM(peer.content), 256)) = LOWER(SHA2(TRIM(item.content), 256))
            SET item.status = CASE
                    WHEN item.content_hash <> LOWER(SHA2(TRIM(item.content), 256))
                        OR peer.id IS NOT NULL THEN 'INVALID'
                    ELSE 'AVAILABLE'
                END,
                item.order_id = NULL, item.locked_at = NULL, item.updated_at = NOW(3)
            WHERE item.id = #{id} AND item.status = 'LOCKED' AND item.order_id = #{orderId}
            """)
    int releaseLock(@Param("id") Long id, @Param("orderId") Long orderId);

    @Update("UPDATE virtual_inventory SET status = 'INVALID', updated_at = NOW(3) WHERE id = #{id} AND status = 'AVAILABLE'")
    int invalidateAvailable(@Param("id") Long id);

    @Update(
            """
            UPDATE virtual_inventory
            SET status = 'SOLD', sold_at = NOW(3), updated_at = NOW(3)
            WHERE id = #{id} AND status = 'LOCKED' AND order_id = #{orderId}
            """)
    int markSold(@Param("id") Long id, @Param("orderId") Long orderId);
}
