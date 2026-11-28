-- Repair generation_task leases without editing applied V14.
-- V14 checksum already matches this database, but generation_task may lack
-- lease_owner, lease_until, and idx_generation_task_lease. Fresh databases
-- whose V14 created those objects take the no-op branch.
-- Nullable adds and one secondary index only. No deletes and no data rewrites.

SET @generation_task_lease_owner = (
    SELECT IF(
        EXISTS (
            SELECT 1
            FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'generation_task'
              AND COLUMN_NAME = 'lease_owner'
        ),
        'SELECT 1',
        'ALTER TABLE generation_task ADD COLUMN lease_owner VARCHAR(64) NULL AFTER attempts'
    )
);
PREPARE generation_task_lease_stmt FROM @generation_task_lease_owner;
EXECUTE generation_task_lease_stmt;
DEALLOCATE PREPARE generation_task_lease_stmt;

SET @generation_task_lease_until = (
    SELECT IF(
        EXISTS (
            SELECT 1
            FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'generation_task'
              AND COLUMN_NAME = 'lease_until'
        ),
        'SELECT 1',
        'ALTER TABLE generation_task ADD COLUMN lease_until DATETIME(3) NULL AFTER lease_owner'
    )
);
PREPARE generation_task_lease_stmt FROM @generation_task_lease_until;
EXECUTE generation_task_lease_stmt;
DEALLOCATE PREPARE generation_task_lease_stmt;

SET @generation_task_lease_index = (
    SELECT IF(
        EXISTS (
            SELECT 1
            FROM information_schema.STATISTICS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'generation_task'
              AND INDEX_NAME = 'idx_generation_task_lease'
        ),
        'SELECT 1',
        'ALTER TABLE generation_task ADD INDEX idx_generation_task_lease (status, lease_until)'
    )
);
PREPARE generation_task_lease_stmt FROM @generation_task_lease_index;
EXECUTE generation_task_lease_stmt;
DEALLOCATE PREPARE generation_task_lease_stmt;
