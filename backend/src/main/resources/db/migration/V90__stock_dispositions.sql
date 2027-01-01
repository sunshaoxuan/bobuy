create table if not exists bb_stock_disposition (
    merchant_id bigint not null,
    operation_id uuid not null,
    stock_unit_id uuid not null references bb_stock_unit(id),
    stock_revision bigint not null,
    allocation_id uuid not null,
    order_id bigint not null,
    line_id bigint not null,
    action varchar(24) not null check (action in ('RETURN_STORE','PUBLIC','TRANSFER','CORRECTION')),
    destination_allocation_id uuid,
    reason varchar(500) not null check (trim(reason)<>''),
    recorded_at timestamp with time zone not null default current_timestamp,
    primary key (merchant_id,operation_id),
    foreign key (order_id,line_id) references bb_draft_order_snapshot(order_id,line_id),
    check ((action='TRANSFER')=(destination_allocation_id is not null))
);
create index if not exists bb_stock_disposition_unit on bb_stock_disposition(stock_unit_id,recorded_at);
