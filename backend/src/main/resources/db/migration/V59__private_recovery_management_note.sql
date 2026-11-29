ALTER TABLE bb_product_catalog_recovery ADD COLUMN IF NOT EXISTS management_note VARCHAR(2000);
ALTER TABLE bb_product_catalog_recovery ADD COLUMN IF NOT EXISTS management_note_captured BOOLEAN NOT NULL DEFAULT FALSE;
