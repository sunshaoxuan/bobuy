ALTER TABLE bb_user ADD COLUMN primary_address_id uuid;
ALTER TABLE bb_user ADD COLUMN additional_addresses jsonb;
