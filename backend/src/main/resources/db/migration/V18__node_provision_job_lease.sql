ALTER TABLE node_provision_job
    ADD COLUMN lease_owner VARCHAR(128) NULL AFTER entitlement_applied,
    ADD COLUMN lease_token VARCHAR(64) NULL AFTER lease_owner,
    ADD COLUMN lease_until DATETIME(3) NULL AFTER lease_token;

CREATE INDEX idx_node_provision_lease ON node_provision_job (status, lease_until);
