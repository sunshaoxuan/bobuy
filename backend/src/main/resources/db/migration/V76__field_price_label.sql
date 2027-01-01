-- Private capture and immutable successful receipt. No inventory or order effects.
CREATE TABLE IF NOT EXISTS bb_field_price_label (
    merchant_id bigint NOT NULL,
    operation_id varchar(36) NOT NULL,
    photo_sha256 varchar(64) NOT NULL,
    capture text NOT NULL,
    facts text,
    lease_until timestamp with time zone,
    receipt text,
    PRIMARY KEY (merchant_id, operation_id),
    FOREIGN KEY (merchant_id, photo_sha256) REFERENCES bb_costco_onboarding_evidence(merchant_id, sha256)
);
