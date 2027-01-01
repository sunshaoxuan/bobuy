-- Store the product binding independently of the price transaction and image lookup.
CREATE TABLE IF NOT EXISTS bb_field_label_listing (
    merchant_id bigint NOT NULL,
    operation_id varchar(36) NOT NULL,
    product_id varchar(255) NOT NULL,
    product_version bigint NOT NULL,
    created_here boolean NOT NULL,
    sale_unit varchar(80) NOT NULL,
    image_state varchar(24) NOT NULL,
    lookup_until timestamp with time zone,
    candidate text,
    front_hash varchar(64),
    PRIMARY KEY (merchant_id, operation_id),
    FOREIGN KEY (merchant_id, operation_id) REFERENCES bb_field_price_label(merchant_id, operation_id)
);
CREATE INDEX IF NOT EXISTS ix_field_label_product ON bb_field_label_listing(merchant_id,product_id,created_here);
