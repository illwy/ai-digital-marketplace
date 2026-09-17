ALTER TABLE `user` ADD COLUMN email VARCHAR(254) NULL AFTER username;
ALTER TABLE `user` ADD UNIQUE KEY uk_user_email (email);
