create table if not exists bb_merchant_operation_receipt (
    merchant_id bigint not null,
    operation_type varchar(64) not null,
    operation_id uuid not null,
    actor_id bigint not null,
    request_digest char(64) not null,
    result_json text,
    created_at timestamp with time zone not null default current_timestamp,
    primary key (merchant_id, operation_type, operation_id)
);
