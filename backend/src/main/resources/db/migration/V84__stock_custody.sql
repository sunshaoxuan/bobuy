-- V77 remains the unique live allocation. Retain the original identity before releasing it.
create table if not exists bb_stock_release (
    allocation_id uuid primary key,
    decision_id uuid not null references bb_purchase_decision(id),
    stock_unit_id uuid not null references bb_stock_unit(id),
    release_decision_id uuid not null references bb_purchase_decision(id),
    unique (release_decision_id,stock_unit_id)
);
create index if not exists bb_stock_released_unit on bb_stock_release(stock_unit_id);

alter table bb_stock_unit add column if not exists reserved_profile_id uuid references bb_merchant_customer_profile(id);
create index if not exists bb_stock_available on bb_stock_unit(state,reserved_profile_id);
create index if not exists bb_stock_batch_owner on bb_purchase_batch(merchant_id);
create index if not exists bb_stock_line_batch on bb_purchase_line(batch_id);

create table if not exists bb_stock_event (
    stock_unit_id uuid not null references bb_stock_unit(id),
    revision bigint not null,
    actor_id bigint not null,
    operation_id uuid not null,
    action varchar(24) not null,
    previous_profile_id uuid references bb_merchant_customer_profile(id),
    profile_id uuid references bb_merchant_customer_profile(id),
    request_unit_id uuid references bb_request_unit(id),
    allocation_id uuid,
    reason varchar(500) not null,
    occurred_at timestamp with time zone not null default current_timestamp,
    primary key (stock_unit_id,revision)
);
