ALTER TABLE `node_provision_job`
    ADD COLUMN publication_version BIGINT UNSIGNED NULL AFTER publication_status;

CREATE TABLE `node_subscription_publication_sequence` (
    user_id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    version BIGINT UNSIGNED NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
