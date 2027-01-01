create table if not exists bb_purchase_batch (
    id uuid primary key,
    merchant_id bigint not null,
    trip_id bigint references bb_trip(id),
    purchased_at timestamp with time zone not null,
    operation_id uuid not null,
    unique (merchant_id, operation_id)
);

create table if not exists bb_purchase_line (
    id uuid primary key,
    batch_id uuid not null references bb_purchase_batch(id),
    product_id text not null,
    spec text not null,
    sale_unit text not null,
    currency varchar(3) not null,
    price_mode varchar(16) not null check (price_mode in ('PIECE','PER_100G')),
    unique (id, price_mode)
);

-- Weighted stock uses the stock UUID itself as package ID.
create table if not exists bb_stock_unit (
    id uuid primary key,
    purchase_line_id uuid not null,
    ordinal_no integer not null check (ordinal_no > 0),
    price_mode varchar(16) not null,
    original_cost numeric(24,8) check (original_cost >= 0),
    grams numeric(18,4) check (grams > 0),
    revision bigint not null default 1 check (revision > 0),
    state varchar(16) not null default 'AVAILABLE' check (state in ('AVAILABLE','ALLOCATED','RESERVED','FROZEN')),
    unique (purchase_line_id, ordinal_no),
    foreign key (purchase_line_id, price_mode) references bb_purchase_line(id, price_mode),
    check ((price_mode='PIECE' and grams is null) or (price_mode='PER_100G' and grams is not null))
);

-- Append one event per accepted line revision, including shortage-only decisions.
create table if not exists bb_purchase_decision (
    id uuid primary key,
    merchant_id bigint not null,
    operation_id uuid not null,
    order_id bigint not null,
    line_id bigint not null,
    order_revision bigint not null,
    revision bigint not null check (revision > 0),
    shortage integer not null check (shortage >= 0),
    reason varchar(500),
    recorded_at timestamp with time zone not null default current_timestamp,
    foreign key (order_id,line_id) references bb_draft_order_snapshot(order_id,line_id),
    unique (order_id,line_id,revision),
    unique (merchant_id,operation_id),
    check (shortage=0 or (reason is not null and trim(reason)<>''))
);

create table if not exists bb_purchase_allocation (
    id uuid primary key,
    decision_id uuid not null references bb_purchase_decision(id),
    stock_unit_id uuid not null unique references bb_stock_unit(id)
);
create index if not exists bb_purchase_by_decision on bb_purchase_allocation(decision_id);
