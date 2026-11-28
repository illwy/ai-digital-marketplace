ALTER TABLE wallet_log
    ADD COLUMN operator_user_id BIGINT UNSIGNED NULL AFTER remark,
    ADD COLUMN source VARCHAR(32) NULL AFTER operator_user_id,
    ADD COLUMN idempotency_key VARCHAR(64) NULL AFTER source;

ALTER TABLE wallet_log
    ADD UNIQUE KEY uk_wallet_log_type_biz_no (type, biz_no);

CREATE INDEX idx_wallet_log_operator ON wallet_log (operator_user_id, created_at);
