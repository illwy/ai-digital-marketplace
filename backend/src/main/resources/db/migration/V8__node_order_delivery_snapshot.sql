ALTER TABLE `order_item`
    ADD COLUMN delivery_type VARCHAR(32) NULL AFTER quantity,
    ADD COLUMN node_duration_days INT NULL AFTER delivery_type,
    ADD COLUMN node_traffic_bytes BIGINT NULL AFTER node_duration_days,
    ADD COLUMN node_device_limit INT NULL AFTER node_traffic_bytes,
    ADD COLUMN node_api_base_url VARCHAR(512) NULL AFTER node_device_limit,
    ADD COLUMN node_web_path VARCHAR(128) NULL AFTER node_api_base_url,
    ADD COLUMN node_inbound_ids_json TEXT NULL AFTER node_web_path;

ALTER TABLE `node_provision_job`
    ADD COLUMN target_expires_at DATETIME(3) NULL AFTER last_error,
    ADD COLUMN entitlement_applied TINYINT(1) NOT NULL DEFAULT 0 AFTER target_expires_at;

ALTER TABLE `node_subscription`
    ADD COLUMN api_base_url VARCHAR(512) NULL AFTER device_limit,
    ADD COLUMN web_path VARCHAR(128) NULL AFTER api_base_url,
    ADD COLUMN inbound_ids_json TEXT NULL AFTER web_path;

-- Historical order_item / node_subscription snapshot columns stay NULL.
-- Runtime must not silently substitute the current node_product_plan.

ALTER TABLE `payment`
    ADD COLUMN success_order_id BIGINT UNSIGNED
        GENERATED ALWAYS AS (IF(`status` = 'SUCCESS', `order_id`, NULL)) STORED,
    ADD UNIQUE KEY uk_payment_success_order (success_order_id);

ALTER TABLE `wallet_log`
    ADD UNIQUE KEY uk_wallet_log_type_biz (`type`, `biz_no`);
