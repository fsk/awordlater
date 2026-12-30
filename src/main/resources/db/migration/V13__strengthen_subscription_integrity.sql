alter table subscriptions
    drop constraint uq_subscriptions_owner_id;

alter table subscriptions
    add constraint ck_subscriptions_terminal_auto_renew
        check (
            status not in ('EXPIRED', 'REFUNDED', 'REVOKED', 'SUPERSEDED')
            or auto_renew_enabled = false
        );

alter table subscriptions
    add constraint ck_subscriptions_lifetime_status
        check (
            plan <> 'LIFETIME'
            or status in ('ACTIVE', 'REVOKED', 'REFUNDED')
        );

alter table subscriptions
    drop constraint ck_subscriptions_provider_subscription_id;

alter table subscriptions
    add constraint ck_subscriptions_provider_subscription_id
        check (
            provider_subscription_id is null
            or (
                char_length(provider_subscription_id) between 1 and 128
                and provider_subscription_id !~ '^[[:space:]]'
                and provider_subscription_id !~ '[[:space:]]$'
            )
        );

alter table subscription_transactions
    drop constraint ck_subscription_transactions_provider_event;

alter table subscription_transactions
    add constraint ck_subscription_transactions_provider_event
        check (
            (
                event_origin = 'PROVIDER'
                and provider_event_id is not null
                and char_length(provider_event_id) between 1 and 128
                and provider_event_id !~ '^[[:space:]]'
                and provider_event_id !~ '[[:space:]]$'
            )
            or (
                event_origin = 'INTERNAL'
                and provider_event_id is null
            )
        );

alter table subscription_transactions
    drop constraint ck_subscription_transactions_provider_transaction_id;

alter table subscription_transactions
    add constraint ck_subscription_transactions_provider_transaction_id
        check (
            provider_transaction_id is null
            or (
                char_length(provider_transaction_id) between 1 and 128
                and provider_transaction_id !~ '^[[:space:]]'
                and provider_transaction_id !~ '[[:space:]]$'
            )
        );
