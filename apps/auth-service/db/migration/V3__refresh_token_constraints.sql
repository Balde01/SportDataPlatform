ALTER TABLE refresh_tokens
ADD CONSTRAINT chk_refresh_tokens_expiry
CHECK (expires_at > created_at),
ADD CONSTRAINT chk_refresh_tokens_revocation
CHECK (revoked_at IS NULL OR revoked_at >= created_at);