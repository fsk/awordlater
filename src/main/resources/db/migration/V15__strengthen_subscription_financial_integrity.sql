alter table subscriptions
    add column current_period_start timestamptz;

update subscriptions
set current_period_start = started_at
where current_period_start is null;

alter table subscriptions
    alter column current_period_start set not null;

create function subscriptions_fill_current_period_start()
returns trigger
language plpgsql
as $$
begin
    if new.current_period_start is null then
        new.current_period_start := new.started_at;
    end if;
    return new;
end;
$$;

create trigger trg_subscriptions_fill_current_period_start
    before insert on subscriptions
    for each row
    execute function subscriptions_fill_current_period_start();

alter table subscription_purchase_requests
    add column reserved_until timestamptz;

alter table subscription_purchase_requests
    add column reserved_at timestamptz;

alter table subscription_purchase_requests
    add column claimed_at timestamptz;

update subscription_purchase_requests
set reserved_until = created_at,
    reserved_at = created_at
where reserved_until is null
   or reserved_at is null;

alter table subscription_purchase_requests
    alter column reserved_until set not null;

alter table subscription_purchase_requests
    alter column reserved_at set not null;

create function subscription_purchase_requests_fill_reserved_until()
returns trigger
language plpgsql
as $$
begin
    if new.reserved_until is null then
        new.reserved_until := new.created_at;
    end if;
    if new.reserved_at is null then
        new.reserved_at := new.created_at;
    end if;
    return new;
end;
$$;

create trigger trg_subscription_purchase_requests_fill_reserved_until
    before insert on subscription_purchase_requests
    for each row
    execute function subscription_purchase_requests_fill_reserved_until();

alter table subscription_purchase_requests
    alter column status type varchar(32);

alter table subscription_purchase_requests
    drop constraint ck_subscription_purchase_requests_status;

alter table subscription_purchase_requests
    add constraint ck_subscription_purchase_requests_status
        check (status in (
            'ACCEPTED',
            'CHARGED',
            'COMPLETED',
            'FAILED',
            'RECONCILIATION_REQUIRED'
        ));

alter table subscriptions
    drop constraint ck_subscriptions_pending_plan;

alter table subscriptions
    add constraint ck_subscriptions_pending_plan
        check (
            (
                pending_plan is null
                and pending_plan_effective_at is null
            )
            or (
                pending_plan is not null
                and pending_plan_effective_at is not null
                and plan in ('MONTHLY', 'YEARLY')
                and pending_plan in ('MONTHLY', 'YEARLY')
                and pending_plan <> plan
                and expires_at is not null
                and pending_plan_effective_at <= expires_at
                and status in ('ACTIVE', 'GRACE_PERIOD')
            )
        );

create unique index uq_subscription_transactions_applied_charge
    on subscription_transactions (provider, provider_transaction_id)
    where provider_transaction_id is not null
      and status = 'APPLIED'
      and event_type in (
          'PURCHASE_SUCCEEDED',
          'LIFETIME_ACTIVATED',
          'RENEWAL_SUCCEEDED'
      );

create unique index uq_subscription_transactions_applied_refund
    on subscription_transactions (provider, provider_transaction_id)
    where provider_transaction_id is not null
      and status = 'APPLIED'
      and event_type in ('REFUND_FULL', 'REFUND_PARTIAL');
