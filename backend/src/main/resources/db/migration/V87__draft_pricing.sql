-- Flyway runs this migration in one PostgreSQL transaction. Do not change the session default.
SET LOCAL lock_timeout = '3s';

-- Unknown placement amounts must survive round trips. Leave existing rows and defaults intact.
alter table bb_order_header alter column total_amount drop not null;

create table if not exists bb_draft_order_gift (
    order_id bigint not null,
    line_id bigint not null,
    actor_id bigint not null,
    reason varchar(500) not null check (trim(reason) <> ''),
    recorded_at timestamp with time zone not null default current_timestamp,
    primary key (order_id,line_id),
    foreign key (order_id,line_id) references bb_draft_order_snapshot(order_id,line_id)
);
