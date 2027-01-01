-- Append-only JPY statements. A merchant profile serializes its own balance changes.
create table if not exists bb_statement (
    id uuid primary key,
    merchant_id bigint not null,
    profile_id uuid not null,
    currency varchar(3) not null check (currency = 'JPY'),
    issued_at timestamp with time zone not null default current_timestamp,
    total_yen bigint not null check(total_yen >= 0),
    due_yen bigint not null check(due_yen >= 0),
    snapshot_json text not null,
    unique(merchant_id,profile_id,id),
    foreign key(merchant_id,profile_id) references bb_merchant_customer_profile(merchant_id,id)
);

create table if not exists bb_statement_share (
    statement_id uuid not null references bb_statement(id),
    order_id bigint not null,
    line_id bigint not null,
    allocation_id uuid primary key,
    stock_id uuid not null unique,
    billed_revision bigint not null,
    final_yen bigint not null check(final_yen > 0),
    foreign key(order_id,line_id,allocation_id,billed_revision)
        references bb_merchant_price_revision(order_id,line_id,allocation_id,revision)
);
create index if not exists bb_statement_order_idx on bb_statement_share(order_id,statement_id);

create table if not exists bb_statement_visit (
    statement_id uuid not null,
    merchant_id bigint not null,
    profile_id uuid not null,
    visit_key varchar(160) not null,
    yen bigint not null check(yen >= 0),
    primary key(merchant_id,profile_id,visit_key),
    foreign key(merchant_id,profile_id,statement_id) references bb_statement(merchant_id,profile_id,id)
);

create table if not exists bb_statement_event (
    merchant_id bigint not null,
    profile_id uuid not null,
    version bigint not null check(version > 0),
    statement_id uuid not null,
    operation_id uuid not null,
    actor_id bigint not null,
    recorded_at timestamp with time zone not null default current_timestamp,
    opening_yen bigint not null,
    net_yen bigint not null,
    charge_yen bigint not null check(charge_yen >= 0),
    closing_yen bigint not null,
    primary key(merchant_id,profile_id,version),
    unique(merchant_id,operation_id),
    foreign key(merchant_id,profile_id,statement_id) references bb_statement(merchant_id,profile_id,id),
    check(closing_yen = opening_yen + net_yen - charge_yen)
);
create index if not exists bb_statement_event_idx on bb_statement_event(statement_id,version);

create table if not exists bb_statement_payment (
    ledger_id bigint primary key references bb_customer_payment_ledger(id),
    merchant_id bigint not null,
    operation_id uuid not null,
    source_key varchar(100) not null,
    kind varchar(12) not null check(kind in ('EXISTING','RECEIVE','REFUND','REVERSAL')),
    tender_yen bigint not null check(tender_yen > 0),
    change_yen bigint not null check(change_yen >= 0 and change_yen < tender_yen),
    original_id bigint references bb_statement_payment(ledger_id),
    reason varchar(255),
    unique(merchant_id,source_key),
    foreign key(merchant_id,operation_id) references bb_statement_event(merchant_id,operation_id),
    check((kind in ('EXISTING','RECEIVE') and original_id is null)
       or (kind in ('REFUND','REVERSAL') and original_id is not null and change_yen=0))
);
create index if not exists bb_statement_payment_op_idx on bb_statement_payment(merchant_id,operation_id);
