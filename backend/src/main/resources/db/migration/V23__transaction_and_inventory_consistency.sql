ALTER TABLE payment MODIFY COLUMN status VARCHAR(32) NOT NULL;
ALTER TABLE wallet_log MODIFY COLUMN idempotency_key VARCHAR(128) NULL;

-- Materialize candidates before updating to avoid selecting from the target table
-- during the update and to preserve every SOLD/LOCKED record unchanged.
CREATE TEMPORARY TABLE v23_duplicate_inventory_ids (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT INTO v23_duplicate_inventory_ids (id)
SELECT item.id
FROM virtual_inventory AS item
LEFT JOIN (
    SELECT product_id, LOWER(SHA2(TRIM(content), 256)) AS canonical_hash
    FROM virtual_inventory
    WHERE status IN ('SOLD', 'LOCKED')
    GROUP BY product_id, LOWER(SHA2(TRIM(content), 256))
) AS occupied ON occupied.product_id = item.product_id
    AND occupied.canonical_hash = LOWER(SHA2(TRIM(item.content), 256))
WHERE item.status = 'AVAILABLE'
    AND (item.content_hash <> LOWER(SHA2(TRIM(item.content), 256))
         OR occupied.canonical_hash IS NOT NULL);

UPDATE virtual_inventory AS item
JOIN v23_duplicate_inventory_ids AS duplicate_item ON duplicate_item.id = item.id
SET item.content_hash = LOWER(SHA2(CONCAT(TRIM(item.content), CHAR(35), item.id), 256)),
    item.status = 'INVALID',
    item.remark = CASE
        WHEN item.remark IS NULL OR item.remark = '' THEN 'duplicate inventory isolated'
        ELSE CONCAT(LEFT(item.remark, 225), '; duplicate inventory isolated')
    END,
    item.updated_at = NOW(3)
WHERE item.status = 'AVAILABLE';

DROP TEMPORARY TABLE v23_duplicate_inventory_ids;
