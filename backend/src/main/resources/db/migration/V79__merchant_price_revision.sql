create table if not exists bb_merchant_price_revision (
    order_id bigint not null,
    line_id bigint not null,
    allocation_id uuid not null,
    revision bigint not null check (revision > 0),
    merchant_id bigint not null,
    operation_id uuid not null,
    actor_id bigint not null,
    recorded_at timestamp with time zone not null default current_timestamp,
    action varchar(16) not null,
    reason varchar(500) not null check (trim(reason) <> ''),
    currency varchar(3) not null,
    minor_digits integer not null check (minor_digits >= 0),
    state varchar(16) not null check (state in ('PENDING','ESTIMATED','CONFIRMED','BILLED')),
    amount numeric(38,8),
    evidence_json text not null,
    primary key (order_id,line_id,allocation_id,revision),
    foreign key (order_id,line_id) references bb_draft_order_snapshot(order_id,line_id),
    unique (merchant_id,operation_id),
    check ((state='PENDING' and amount is null) or
           (state<>'PENDING' and amount is not null and amount > 0 and amount=round(amount,minor_digits)))
);
