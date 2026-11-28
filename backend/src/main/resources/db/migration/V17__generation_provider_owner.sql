-- User-owned generation providers. NULL owner is an admin-managed global provider.
ALTER TABLE generation_provider
    ADD COLUMN owner_user_id BIGINT UNSIGNED NULL AFTER id,
    ADD KEY idx_generation_provider_owner (owner_user_id);

