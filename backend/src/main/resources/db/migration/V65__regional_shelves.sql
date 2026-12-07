-- Add configuration only. Existing orders, publication, and addresses are unchanged.
CREATE TABLE IF NOT EXISTS bb_supplier_shipping_area (
    supplier_id varchar(255) NOT NULL REFERENCES bb_supplier(id) ON DELETE CASCADE,
    area_code varchar(8) NOT NULL REFERENCES bb_geographic_area(code),
    PRIMARY KEY (supplier_id, area_code)
);

CREATE TABLE IF NOT EXISTS bb_product_region_config (
    product_id varchar(255) PRIMARY KEY REFERENCES bb_product(id) ON DELETE CASCADE,
    supplier_id varchar(255) REFERENCES bb_supplier(id),
    shipping_override boolean NOT NULL DEFAULT false
);

CREATE TABLE IF NOT EXISTS bb_product_shipping_area (
    product_id varchar(255) NOT NULL REFERENCES bb_product_region_config(product_id) ON DELETE CASCADE,
    area_code varchar(8) NOT NULL REFERENCES bb_geographic_area(code),
    PRIMARY KEY (product_id, area_code)
);

CREATE TABLE IF NOT EXISTS bb_trip_shelf_area (
    trip_id bigint NOT NULL REFERENCES bb_trip(id) ON DELETE CASCADE,
    area_code varchar(8) NOT NULL REFERENCES bb_geographic_area(code),
    PRIMARY KEY (trip_id, area_code)
);

CREATE TABLE IF NOT EXISTS bb_trip_destination_area (
    trip_id bigint NOT NULL REFERENCES bb_trip(id) ON DELETE CASCADE,
    area_code varchar(8) NOT NULL REFERENCES bb_geographic_area(code),
    PRIMARY KEY (trip_id, area_code)
);

CREATE TABLE IF NOT EXISTS bb_product_shelf_trip (
    product_id varchar(255) NOT NULL REFERENCES bb_product_region_config(product_id) ON DELETE CASCADE,
    trip_id bigint NOT NULL REFERENCES bb_trip(id) ON DELETE CASCADE,
    PRIMARY KEY (product_id, trip_id)
);
CREATE INDEX IF NOT EXISTS ix_bb_product_shelf_trip_trip ON bb_product_shelf_trip(trip_id);

CREATE TABLE IF NOT EXISTS bb_product_purchase_point (
    product_id varchar(255) NOT NULL REFERENCES bb_product_region_config(product_id) ON DELETE CASCADE,
    area_code varchar(8) NOT NULL REFERENCES bb_geographic_area(code),
    PRIMARY KEY (product_id, area_code)
);
