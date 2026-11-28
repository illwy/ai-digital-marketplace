ALTER TABLE `node_subscription_publication_sequence`
    ADD COLUMN entitlement_revision BIGINT UNSIGNED NOT NULL DEFAULT 0 AFTER version,
    ADD COLUMN coordinator_owner VARCHAR(128) NULL AFTER entitlement_revision,
    ADD COLUMN coordinator_token VARCHAR(64) NULL AFTER coordinator_owner,
    ADD COLUMN coordinator_until DATETIME(3) NULL AFTER coordinator_token;

ALTER TABLE `node_subscription`
    ADD COLUMN entitlement_version BIGINT UNSIGNED NOT NULL DEFAULT 0 AFTER status;

CREATE INDEX idx_node_provision_user_status ON node_provision_job (user_id, status);
