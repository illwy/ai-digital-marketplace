-- Earlier S01 releases used the job id as the S03 version. Start above the
-- highest historical job for each user so the first sequence value cannot be stale.
INSERT INTO node_subscription_publication_sequence(user_id, version)
SELECT user_id, MAX(id) FROM node_provision_job GROUP BY user_id
ON DUPLICATE KEY UPDATE version=GREATEST(version, VALUES(version));
