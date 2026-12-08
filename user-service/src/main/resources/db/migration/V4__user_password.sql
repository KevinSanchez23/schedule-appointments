-- Nullable: users registered before passwords existed simply can't log in
ALTER TABLE users ADD COLUMN password_hash VARCHAR(100);
