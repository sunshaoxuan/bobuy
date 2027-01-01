create table if not exists bb_request_unit (
    id uuid primary key,
    merchant_id bigint not null references bb_user(id),
    profile_id uuid,
    product_id varchar(255) not null,
    sale_unit varchar(64) not null,
    evidence varchar(500) not null,
    message_id bigint,
    ordinal_no integer not null check (ordinal_no > 0),
    source_order_id bigint,
    source_line_id bigint,
    requested_at timestamp,
    recorded_at timestamp with time zone not null default current_timestamp,
    revision bigint not null default 1 check (revision > 0),
    state varchar(16) not null default 'PENDING',
    execution_id uuid,
    stock_unit_id uuid,
    foreign key (merchant_id,profile_id) references bb_merchant_customer_profile(merchant_id,id),
    foreign key (source_order_id,source_line_id) references bb_order_line_ref(order_id,line_id),
    check ((source_order_id is null) = (source_line_id is null)),
    unique (merchant_id,message_id,product_id,ordinal_no),
    unique (merchant_id,stock_unit_id),
    check ((state in ('PENDING','CANCELLED') and execution_id is null and stock_unit_id is null)
        or (state='ACTIVE' and execution_id is not null and stock_unit_id is null)
        or (state='FULFILLED' and execution_id is null and stock_unit_id is not null))
);
create index if not exists bb_request_queue on bb_request_unit(merchant_id,state,recorded_at,id);
create table if not exists bb_request_event (
    unit_id uuid not null references bb_request_unit(id),
    revision bigint not null,
    actor_id bigint not null,
    operation_id uuid not null,
    action varchar(24) not null,
    reason varchar(500),
    execution_id uuid,
    stock_unit_id uuid,
    occurred_at timestamp with time zone not null default current_timestamp,
    primary key (unit_id,revision)
);
