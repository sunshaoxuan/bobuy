create table if not exists bb_delivery_route (
    merchant_id bigint not null,
    trip_id bigint not null,
    revision bigint not null check (revision > 0),
    order_ids text not null,
    primary key (merchant_id,trip_id)
);

-- Historical references survive removal of an unsuccessful allocation.
create table if not exists bb_delivery_attempt (
    merchant_id bigint not null,
    operation_id uuid not null,
    actor_id bigint not null,
    trip_id bigint not null,
    profile_id uuid not null,
    order_id bigint not null,
    line_id bigint not null,
    allocation_id uuid not null,
    stock_id uuid not null,
    stock_revision bigint not null,
    review_revision bigint not null,
    attempt bigint not null check (attempt > 0),
    outcome varchar(12) not null,
    visit_id uuid,
    reason varchar(500),
    address_json text not null,
    occurred_at timestamp with time zone not null default current_timestamp,
    primary key (merchant_id,allocation_id,attempt),
    unique (merchant_id,operation_id,allocation_id),
    check ((outcome='FAILED' and reason is not null and trim(reason)<>'' and visit_id is null)
        or (outcome='DELIVERED' and visit_id is not null and reason is null)
        or (outcome='PICKUP' and visit_id is null and reason is null))
);
create index if not exists bb_delivery_person on bb_delivery_attempt(merchant_id,profile_id,occurred_at);
create index if not exists bb_delivery_trip on bb_delivery_attempt(merchant_id,trip_id,order_id);
create table if not exists bb_delivery_final (
    merchant_id bigint not null,
    allocation_id uuid not null,
    attempt bigint not null,
    stock_id uuid not null,
    primary key (merchant_id,allocation_id),
    unique (merchant_id,stock_id),
    foreign key (merchant_id,allocation_id,attempt)
        references bb_delivery_attempt(merchant_id,allocation_id,attempt)
);
create table if not exists bb_delivery_address (
    merchant_id bigint not null,
    trip_id bigint not null,
    order_id bigint not null,
    profile_id uuid not null,
    operation_id uuid not null,
    address_json text not null,
    recorded_at timestamp with time zone not null default current_timestamp,
    primary key (merchant_id,trip_id,order_id),
    unique (merchant_id,operation_id)
);
