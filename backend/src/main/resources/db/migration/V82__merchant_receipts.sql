-- D2 keeps private evidence separate from legacy picking and order totals.
create table if not exists bb_shop_receipt (
    id uuid primary key,
    merchant_id bigint not null,
    trip_id bigint references bb_trip(id),
    image_digest char(64) not null,
    image_base64 text not null,
    file_name text not null,
    ticket_no text,
    store_name text,
    sold_at timestamp with time zone,
    currency varchar(3) not null,
    paid numeric(24,8) not null check (paid >= 0),
    revision bigint not null default 0,
    unique (merchant_id,image_digest)
);

create table if not exists bb_shop_candidate (
    id uuid primary key,
    receipt_id uuid not null references bb_shop_receipt(id),
    base_revision bigint not null,
    recognition text not null,
    created_at timestamp with time zone not null default current_timestamp
);

create table if not exists bb_shop_review (
    receipt_id uuid not null references bb_shop_receipt(id),
    revision bigint not null,
    operation_id uuid not null,
    actor_id bigint not null,
    snapshot text not null,
    reviewed_at timestamp with time zone not null default current_timestamp,
    primary key (receipt_id,revision)
);

create table if not exists bb_shop_line (
    receipt_id uuid not null references bb_shop_receipt(id),
    line_id uuid not null,
    primary key (receipt_id,line_id)
);

-- V77 stock is indivisible. Never reference its transient customer allocation.
create table if not exists bb_shop_share (
    stock_unit_id uuid primary key references bb_stock_unit(id),
    purchase_line_id uuid not null references bb_purchase_line(id),
    receipt_id uuid not null,
    line_id uuid not null,
    revision bigint not null,
    net numeric(24,8) not null check (net >= 0),
    discount numeric(24,8) not null check (discount >= 0),
    foreign key (receipt_id,line_id) references bb_shop_line(receipt_id,line_id),
    foreign key (receipt_id,revision) references bb_shop_review(receipt_id,revision)
);
create index if not exists bb_shop_share_line on bb_shop_share(receipt_id,line_id);
