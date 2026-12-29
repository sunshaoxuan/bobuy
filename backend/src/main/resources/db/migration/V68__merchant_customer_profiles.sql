-- Identity fills existing rows and keeps V66 writers (including quick drafts) working.
ALTER TABLE bb_merchant_customer_profile
    ADD COLUMN IF NOT EXISTS profile_number bigint GENERATED ALWAYS AS IDENTITY;
CREATE UNIQUE INDEX IF NOT EXISTS bb_merchant_profile_number_uk
    ON bb_merchant_customer_profile(profile_number);

-- Private to the merchant. Never copied to customer addresses or order snapshots.
ALTER TABLE bb_merchant_customer_profile ADD COLUMN IF NOT EXISTS contact_json text;
