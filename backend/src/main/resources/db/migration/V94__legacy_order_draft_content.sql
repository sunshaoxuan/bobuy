-- Existing drafts remain empty at revision zero. No account linkage is created.
alter table bb_merchant_order_draft add column if not exists content_json text;
alter table bb_merchant_order_draft add column if not exists revision bigint not null default 0;
alter table bb_merchant_order_draft add column if not exists trip_entry boolean not null default false;
