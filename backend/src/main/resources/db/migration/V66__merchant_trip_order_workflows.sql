ALTER TABLE bb_trip ADD COLUMN IF NOT EXISTS cancelled_at timestamp;
ALTER TABLE bb_trip ADD COLUMN IF NOT EXISTS cancellation_reason varchar(500);
ALTER TABLE bb_trip ADD COLUMN IF NOT EXISTS cancelled_by bigint;
ALTER TABLE bb_trip DROP CONSTRAINT IF EXISTS bb_trip_workflow_status_valid;
ALTER TABLE bb_trip ADD CONSTRAINT bb_trip_workflow_status_valid
    CHECK (status IN ('PUBLISHED','IN_PROGRESS','COMPLETED','SETTLED','CANCELLED'));

ALTER TABLE bb_order_header ADD COLUMN IF NOT EXISTS held_at timestamp;
ALTER TABLE bb_order_header ADD COLUMN IF NOT EXISTS held_from_trip_id bigint REFERENCES bb_trip(id);

CREATE TABLE IF NOT EXISTS bb_merchant_customer_profile (
    id uuid PRIMARY KEY,
    merchant_id bigint NOT NULL REFERENCES bb_user(id),
    alias varchar(120) NOT NULL,
    account_id bigint REFERENCES bb_user(id),
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT bb_merchant_profile_owner_id UNIQUE (merchant_id, id),
    CONSTRAINT bb_merchant_profile_account UNIQUE (merchant_id, account_id)
);

ALTER TABLE bb_order_header ADD COLUMN IF NOT EXISTS merchant_profile_id uuid REFERENCES bb_merchant_customer_profile(id);
CREATE INDEX IF NOT EXISTS bb_order_merchant_profile_idx ON bb_order_header(merchant_profile_id);

CREATE TABLE IF NOT EXISTS bb_merchant_order_draft (
    id uuid PRIMARY KEY,
    merchant_id bigint NOT NULL REFERENCES bb_user(id),
    trip_id bigint NOT NULL REFERENCES bb_trip(id),
    order_id bigint REFERENCES bb_order_header(id) ON DELETE SET NULL,
    profile_id uuid,
    account_id bigint REFERENCES bb_user(id),
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT bb_draft_profile_owner FOREIGN KEY (merchant_id, profile_id)
        REFERENCES bb_merchant_customer_profile(merchant_id, id),
    CONSTRAINT bb_draft_single_customer CHECK ((profile_id IS NULL) <> (account_id IS NULL))
);
CREATE INDEX IF NOT EXISTS bb_merchant_draft_trip_idx ON bb_merchant_order_draft(trip_id);
