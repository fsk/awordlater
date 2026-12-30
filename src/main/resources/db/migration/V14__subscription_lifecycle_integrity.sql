alter table subscriptions
    add column billing_anchor_at timestamptz;

update subscriptions
set billing_anchor_at = started_at
where billing_anchor_at is null;

alter table subscriptions
    alter column billing_anchor_at set not null;

create function subscriptions_fill_billing_anchor()
returns trigger
language plpgsql
as $$
begin
    if new.billing_anchor_at is null then
        new.billing_anchor_at := new.started_at;
    end if;
    return new;
end;
$$;

create trigger trg_subscriptions_fill_billing_anchor
    before insert on subscriptions
    for each row
    execute function subscriptions_fill_billing_anchor();

alter table subscriptions
    add column replaces_subscription_id uuid;

alter table subscriptions
    add constraint ck_subscriptions_replaces_not_self
        check (
            replaces_subscription_id is null
            or replaces_subscription_id <> id
        );

alter table subscriptions
    add constraint ck_subscriptions_replaces_lifetime
        check (
            replaces_subscription_id is null
            or plan = 'LIFETIME'
        );

alter table subscriptions
    add constraint fk_subscriptions_replaces_owner
        foreign key (owner_id, replaces_subscription_id, provider)
        references subscriptions (owner_id, id, provider)
        on delete restrict;

alter table subscription_transactions
    add column original_transaction_id uuid;

alter table subscription_transactions
    add column original_provider_transaction_id varchar(128);

alter table subscription_transactions
    add constraint fk_subscription_transactions_original
        foreign key (original_transaction_id)
        references subscription_transactions (id)
        on delete restrict;

alter table subscription_transactions
    add constraint ck_subscription_transactions_original_provider_transaction_id
        check (
            original_provider_transaction_id is null
            or (
                char_length(original_provider_transaction_id) between 1 and 128
                and original_provider_transaction_id !~ '^[[:space:]]'
                and original_provider_transaction_id !~ '[[:space:]]$'
            )
        );

create index idx_subscription_transactions_original
    on subscription_transactions (original_transaction_id)
    where original_transaction_id is not null;

alter table subscription_transactions
    drop constraint ck_subscription_transactions_event_type;

alter table subscription_transactions
    add constraint ck_subscription_transactions_event_type
        check (event_type in (
            'PURCHASE_SUCCEEDED',
            'PURCHASE_FAILED',
            'RENEWAL_SUCCEEDED',
            'RENEWAL_FAILED',
            'AUTO_RENEW_DISABLED',
            'AUTO_RENEW_ENABLED',
            'PLAN_CHANGE_SCHEDULED',
            'PLAN_CHANGE_APPLIED',
            'LIFETIME_ACTIVATED',
            'EXPIRED',
            'REFUND_FULL',
            'REFUND_PARTIAL',
            'REVOKED',
            'PREVIOUS_SUBSCRIPTION_RESTORED'
        ));

create table subscription_purchase_requests (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    request_id varchar(128) not null,
    plan varchar(16) not null,
    provider varchar(16) not null,
    request_fingerprint varchar(64) not null,
    status varchar(16) not null,
    subscription_id uuid,
    provider_event_id varchar(128),
    provider_subscription_id varchar(128),
    provider_transaction_id varchar(128),
    occurred_at timestamptz,
    period_start timestamptz,
    period_end timestamptz,
    amount numeric(19, 4),
    currency varchar(3),
    created_at timestamptz not null,
    updated_at timestamptz not null,
    version bigint not null,
    constraint pk_subscription_purchase_requests primary key (id),
    constraint uq_subscription_purchase_requests_owner_request
        unique (owner_id, request_id),
    constraint fk_subscription_purchase_requests_owner
        foreign key (owner_id) references accounts (id) on delete restrict,
    constraint fk_subscription_purchase_requests_subscription_owner
        foreign key (owner_id, subscription_id, provider)
        references subscriptions (owner_id, id, provider)
        on delete restrict,
    constraint ck_subscription_purchase_requests_plan
        check (plan in ('MONTHLY', 'YEARLY', 'LIFETIME')),
    constraint ck_subscription_purchase_requests_provider
        check (provider in ('MOCK')),
    constraint ck_subscription_purchase_requests_status
        check (status in ('ACCEPTED', 'CHARGED', 'COMPLETED', 'FAILED')),
    constraint ck_subscription_purchase_requests_request_id
        check (
            char_length(request_id) between 1 and 128
            and request_id !~ '^[[:space:]]'
            and request_id !~ '[[:space:]]$'
        ),
    constraint ck_subscription_purchase_requests_fingerprint
        check (request_fingerprint ~ '^[0-9a-f]{64}$'),
    constraint ck_subscription_purchase_requests_amount_currency
        check (
            (amount is null and currency is null)
            or (amount is not null and currency is not null)
        )
);

create index idx_subscription_purchase_requests_owner_status
    on subscription_purchase_requests (owner_id, status);
