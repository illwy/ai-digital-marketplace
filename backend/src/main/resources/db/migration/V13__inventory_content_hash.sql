ALTER TABLE `virtual_inventory`
    ADD COLUMN `content_hash` CHAR(64) NULL AFTER `content`;

UPDATE `virtual_inventory`
SET `content_hash` = LOWER(SHA2(TRIM(`content`), 256))
WHERE `content_hash` IS NULL;

UPDATE `virtual_inventory` AS vi
INNER JOIN (
    SELECT `product_id`, `content_hash`, MIN(`id`) AS keep_id
    FROM `virtual_inventory`
    GROUP BY `product_id`, `content_hash`
    HAVING COUNT(*) > 1
) AS d
    ON vi.`product_id` = d.`product_id`
   AND vi.`content_hash` = d.`content_hash`
   AND vi.`id` <> d.`keep_id`
SET
    vi.`content_hash` = LOWER(SHA2(CONCAT(TRIM(vi.`content`), CHAR(35), vi.`id`), 256)),
    vi.`status` = IF(vi.`status` = 'AVAILABLE', 'INVALID', vi.`status`),
    vi.`remark` = CASE
        WHEN vi.`remark` IS NULL OR vi.`remark` = '' THEN 'duplicate inventory isolated'
        ELSE CONCAT(LEFT(vi.`remark`, 200), '; duplicate inventory isolated')
    END;

ALTER TABLE `virtual_inventory`
    MODIFY COLUMN `content_hash` CHAR(64) NOT NULL,
    ADD UNIQUE KEY `uk_inventory_product_content_hash` (`product_id`, `content_hash`);
