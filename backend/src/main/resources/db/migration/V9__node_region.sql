-- Region metadata for node plans, order snapshots and subscriptions.
ALTER TABLE `node_product_plan`
    ADD COLUMN region VARCHAR(64) NULL AFTER device_limit;

ALTER TABLE `order_item`
    ADD COLUMN node_region VARCHAR(64) NULL AFTER node_inbound_ids_json;

ALTER TABLE `node_subscription`
    ADD COLUMN region VARCHAR(64) NULL AFTER device_limit;
