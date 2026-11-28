ALTER TABLE `node_provision_job`
    ADD COLUMN remote_client_id BIGINT UNSIGNED NULL AFTER entitlement_applied,
    ADD COLUMN remote_client_name VARCHAR(128) NULL AFTER remote_client_id,
    ADD COLUMN remote_links_json TEXT NULL AFTER remote_client_name,
    ADD COLUMN remote_primary_uri TEXT NULL AFTER remote_links_json,
    ADD COLUMN subscription_url TEXT NULL AFTER remote_primary_uri,
    ADD COLUMN publication_status VARCHAR(24) NOT NULL DEFAULT 'PENDING' AFTER subscription_url;

CREATE INDEX idx_node_provision_publication ON node_provision_job (status, publication_status);
