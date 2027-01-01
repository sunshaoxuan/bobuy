-- D4 archives and removes current allocations. Keep their identities as historical values.
create table if not exists bb_pick_review (
    merchant_id bigint not null,
    allocation_id uuid not null,
    revision bigint not null check (revision > 0),
    operation_id uuid not null,
    trip_id bigint not null,
    profile_id uuid not null,
    order_id bigint not null,
    line_id bigint not null,
    order_revision bigint not null,
    decision_revision bigint not null,
    stock_unit_id uuid not null references bb_stock_unit(id),
    stock_revision bigint not null check (stock_revision > 0),
    grams numeric(18,4),
    picked boolean not null,
    recorded_at timestamp with time zone not null default current_timestamp,
    primary key (merchant_id, allocation_id, revision),
    unique (merchant_id, operation_id)
);
