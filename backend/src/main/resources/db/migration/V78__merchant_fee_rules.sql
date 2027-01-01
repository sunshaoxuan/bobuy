-- Append-only. Each successor closes the preceding interval for this scope.
CREATE TABLE IF NOT EXISTS bb_fee_freight (
    merchant_id bigint NOT NULL REFERENCES bb_user(id),
    profile_id uuid,
    target_key varchar(36) NOT NULL,
    area_code varchar(8) NOT NULL REFERENCES bb_geographic_area(code),
    version bigint NOT NULL CHECK (version > 0),
    effective_at timestamp with time zone NOT NULL,
    actor_id bigint NOT NULL REFERENCES bb_user(id),
    currency varchar(3) NOT NULL DEFAULT 'JPY' CHECK (currency = 'JPY'),
    amount bigint CHECK (amount >= 0),
    PRIMARY KEY (merchant_id, target_key, area_code, version),
    FOREIGN KEY (merchant_id, profile_id) REFERENCES bb_merchant_customer_profile(merchant_id, id),
    CHECK (target_key = coalesce(cast(profile_id as varchar(36)), 'BASE')),
    CHECK (profile_id IS NOT NULL OR amount IS NOT NULL)
);

CREATE TABLE IF NOT EXISTS bb_fee_service (
    merchant_id bigint NOT NULL REFERENCES bb_user(id),
    profile_id uuid,
    target_key varchar(36) NOT NULL,
    version bigint NOT NULL CHECK (version > 0),
    effective_at timestamp with time zone NOT NULL,
    actor_id bigint NOT NULL REFERENCES bb_user(id),
    currency varchar(3) NOT NULL DEFAULT 'JPY' CHECK (currency = 'JPY'),
    fee_mode varchar(12) NOT NULL,
    amount bigint CHECK (amount >= 0),
    percent_rate numeric(12,6) CHECK (percent_rate >= 0),
    PRIMARY KEY (merchant_id, target_key, version),
    FOREIGN KEY (merchant_id, profile_id) REFERENCES bb_merchant_customer_profile(merchant_id, id),
    CHECK (target_key = coalesce(cast(profile_id as varchar(36)), 'BASE')),
    CHECK ((fee_mode = 'PER_PACKAGE' AND amount IS NOT NULL AND percent_rate IS NULL)
        OR (fee_mode = 'PERCENT' AND amount IS NULL AND percent_rate IS NOT NULL)
        OR (fee_mode = 'FREE' AND amount IS NULL AND percent_rate IS NULL)
        OR (fee_mode = 'INHERIT' AND profile_id IS NOT NULL AND amount IS NULL AND percent_rate IS NULL))
);
