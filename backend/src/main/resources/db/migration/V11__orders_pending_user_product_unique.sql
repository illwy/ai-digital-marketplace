-- One pending order per user and product.
-- Generated column is NULL for non-PENDING rows so paid/cancelled/expired history can repeat.
ALTER TABLE orders
    ADD COLUMN product_id BIGINT UNSIGNED NULL AFTER user_id;

UPDATE orders o
INNER JOIN order_item i ON i.order_id = o.id
SET o.product_id = i.product_id
WHERE o.product_id IS NULL;

UPDATE orders o
INNER JOIN (
    SELECT user_id, product_id, MIN(id) AS keep_id
    FROM orders
    WHERE pay_status = 'PENDING' AND product_id IS NOT NULL
    GROUP BY user_id, product_id
    HAVING COUNT(*) > 1
) dup ON o.user_id = dup.user_id
    AND o.product_id = dup.product_id
    AND o.id <> dup.keep_id
SET o.pay_status = 'CANCELLED', o.updated_at = NOW(3)
WHERE o.pay_status = 'PENDING';

UPDATE virtual_inventory vi
INNER JOIN orders cancelled ON cancelled.id = vi.order_id
INNER JOIN orders kept
    ON kept.user_id = cancelled.user_id
   AND kept.product_id = cancelled.product_id
   AND kept.pay_status = 'PENDING'
   AND kept.id <> cancelled.id
SET vi.status = 'AVAILABLE',
    vi.order_id = NULL,
    vi.locked_at = NULL,
    vi.updated_at = NOW(3)
WHERE cancelled.pay_status = 'CANCELLED'
  AND vi.status = 'LOCKED';

ALTER TABLE orders
    ADD COLUMN pending_product_id BIGINT UNSIGNED
        GENERATED ALWAYS AS (IF(pay_status = 'PENDING', product_id, NULL)) STORED,
    ADD UNIQUE KEY uk_orders_pending_user_product (user_id, pending_product_id);
