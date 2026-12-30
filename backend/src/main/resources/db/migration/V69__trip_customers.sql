CREATE TABLE IF NOT EXISTS bb_trip_customer (
    trip_id bigint NOT NULL REFERENCES bb_trip(id) ON DELETE CASCADE,
    merchant_id bigint NOT NULL,
    profile_id uuid NOT NULL,
    PRIMARY KEY (trip_id, profile_id),
    FOREIGN KEY (merchant_id, profile_id) REFERENCES bb_merchant_customer_profile(merchant_id, id)
);
