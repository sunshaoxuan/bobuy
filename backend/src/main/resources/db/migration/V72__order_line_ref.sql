CREATE TABLE IF NOT EXISTS bb_order_line_ref (
    order_id bigint NOT NULL REFERENCES bb_order_header(id),
    line_id bigint NOT NULL,
    merchant_id bigint NOT NULL,
    origin_order_id bigint NOT NULL,
    origin_line_id bigint NOT NULL,
    draft_id uuid,
    draft_line_id varchar(128),
    inactive boolean NOT NULL DEFAULT false,
    PRIMARY KEY (order_id, line_id),
    CONSTRAINT fk_line_origin FOREIGN KEY (origin_order_id, origin_line_id)
        REFERENCES bb_order_line_ref(order_id, line_id),
    CONSTRAINT ck_line_draft CHECK ((draft_id IS NULL AND draft_line_id IS NULL)
        OR (draft_id IS NOT NULL AND draft_line_id IS NOT NULL AND trim(draft_line_id) <> ''))
);
