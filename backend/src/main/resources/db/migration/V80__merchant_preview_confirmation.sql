create table if not exists bb_preview_confirmation (
    merchant_id bigint not null,
    operation_id uuid not null,
    profile_id uuid not null,
    draft_id uuid references bb_merchant_multi_draft(id),
    order_id bigint,
    before_revision bigint,
    after_revision bigint not null,
    evidence_json text not null,
    confirmed_at timestamp with time zone not null default current_timestamp,
    primary key (merchant_id,operation_id),
    foreign key (merchant_id,profile_id) references bb_merchant_customer_profile(merchant_id,id),
    check ((draft_id is not null and order_id is null and before_revision is null)
        or (draft_id is null and order_id is not null and before_revision is not null))
);

create table if not exists bb_preview_source (
    merchant_id bigint not null,
    source_key varchar(64) not null,
    message_id bigint,
    operation_id uuid not null,
    primary key (merchant_id,source_key),
    unique (merchant_id,message_id),
    foreign key (merchant_id,operation_id) references bb_preview_confirmation(merchant_id,operation_id)
);

create table if not exists bb_preview_fragment (
    merchant_id bigint not null,
    fragment_id uuid not null,
    source_key varchar(64) not null,
    primary key (merchant_id,fragment_id),
    foreign key (merchant_id,source_key) references bb_preview_source(merchant_id,source_key)
);
