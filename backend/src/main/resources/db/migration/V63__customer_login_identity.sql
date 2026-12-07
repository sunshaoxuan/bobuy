CREATE TABLE IF NOT EXISTS bb_customer_login_identity (
    id VARCHAR(36) PRIMARY KEY,
    provider VARCHAR(16) NOT NULL CHECK (provider IN ('google.com', 'apple.com')),
    provider_subject VARCHAR(255) NOT NULL,
    user_id BIGINT NOT NULL REFERENCES bb_user(id) ON DELETE CASCADE,
    CONSTRAINT uk_customer_identity_subject UNIQUE (provider, provider_subject),
    CONSTRAINT uk_customer_identity_user_provider UNIQUE (user_id, provider)
);

ALTER TABLE bb_refresh_token_session
    ADD COLUMN IF NOT EXISTS customer_sso BOOLEAN NOT NULL DEFAULT FALSE;
