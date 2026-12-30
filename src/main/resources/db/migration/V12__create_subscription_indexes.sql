create index idx_subscriptions_owner_started
    on subscriptions (owner_id, started_at desc, id desc);

create index idx_subscription_transactions_subscription_recorded
    on subscription_transactions (subscription_id, recorded_at, id)
    where subscription_id is not null;

create index idx_subscription_transactions_owner_recorded
    on subscription_transactions (owner_id, recorded_at desc, id desc);

create index idx_subscription_transactions_provider_transaction
    on subscription_transactions (provider, provider_transaction_id)
    where provider_transaction_id is not null;
