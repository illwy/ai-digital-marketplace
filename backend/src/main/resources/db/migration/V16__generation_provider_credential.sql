-- Optional admin-entered provider API key. Ciphertext only; never selected into API responses.
ALTER TABLE generation_provider
    ADD COLUMN credential_ciphertext TEXT NULL AFTER credential_env_name;
