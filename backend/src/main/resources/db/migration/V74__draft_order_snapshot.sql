-- B2 owns immutable placement evidence. Subsequent allocation/price changes never replace it.
create table if not exists bb_draft_order_snapshot (
    order_id bigint not null,
    line_id bigint not null,
    draft_id uuid not null references bb_merchant_multi_draft(id),
    draft_line_id uuid not null,
    product_id text not null,
    quantity integer not null check (quantity > 0),
    currency varchar(3) not null,
    spec text not null,
    sale_unit text not null,
    price_mode varchar(16) not null check (price_mode in ('PIECE','PER_100G')),
    snapshot_rate numeric(24,8) check (snapshot_rate > 0),
    quote_ref text,
    manual_rate numeric(24,8) check (manual_rate > 0),
    actor_id bigint not null,
    captured_at timestamp with time zone not null default current_timestamp,
    primary key (order_id, line_id),
    foreign key (order_id, line_id) references bb_order_line_ref(order_id, line_id),
    unique (draft_id, draft_line_id),
    check ((snapshot_rate is null) = (quote_ref is null))
);

create table if not exists bb_draft_fragment_disposition (
    draft_id uuid not null references bb_merchant_multi_draft(id),
    fragment_id uuid not null,
    reason varchar(500) not null check (trim(reason) <> ''),
    actor_id bigint not null,
    recorded_at timestamp with time zone not null default current_timestamp,
    primary key (draft_id, fragment_id)
);
