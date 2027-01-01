create table if not exists bb_merchant_multi_draft (
    id uuid primary key,
    merchant_id bigint not null,
    profile_id uuid not null,
    trip_id bigint references bb_trip(id),
    revision bigint not null default 1 check (revision > 0),
    state varchar(16) not null default 'DRAFT',
    content_json text not null,
    created_at timestamp with time zone not null default current_timestamp,
    updated_at timestamp with time zone not null default current_timestamp,
    void_reason varchar(500),
    void_by bigint,
    void_at timestamp with time zone,
    order_id bigint unique references bb_order_header(id),
    foreign key (merchant_id, profile_id) references bb_merchant_customer_profile(merchant_id, id),
    check ((state = 'VOIDED' and void_reason is not null and void_by is not null
             and void_at is not null and order_id is null)
        or (void_reason is null and void_by is null and void_at is null
            and ((state = 'DRAFT' and order_id is null) or (state = 'SUBMITTED' and order_id is not null))))
);
create index if not exists bb_multi_draft_list on bb_merchant_multi_draft(merchant_id, state, updated_at desc);
