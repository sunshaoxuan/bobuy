-- Legacy products retain an unknown basis. Never derive a cost from a quote.
ALTER TABLE bb_product ADD COLUMN IF NOT EXISTS merchant_basis jsonb;
