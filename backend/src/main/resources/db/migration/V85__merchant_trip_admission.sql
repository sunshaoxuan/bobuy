-- Absence preserves the legacy workflow. A stopped trip never returns to legacy allocation.
create table if not exists bb_merchant_trip_admission (
    trip_id bigint primary key references bb_trip(id),
    merchant_id bigint not null references bb_user(id),
    mode varchar(16) not null check (mode in ('ACTIVE','READ_ONLY')),
    activated_at timestamp with time zone not null default current_timestamp,
    stopped_at timestamp with time zone,
    check ((mode='ACTIVE' and stopped_at is null) or (mode='READ_ONLY' and stopped_at is not null))
);
