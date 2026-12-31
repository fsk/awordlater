alter table subscription_transactions
    add column coverage_start_at timestamptz;

alter table subscription_transactions
    add column coverage_end_at timestamptz;

alter table subscription_transactions
    add column purchased_plan varchar(16);

alter table subscription_transactions
    add column provider_subscription_id varchar(128);

update subscription_transactions payment
set coverage_start_at = coalesce(request.period_start, subscription.started_at),
    coverage_end_at = request.period_end,
    purchased_plan = request.plan,
    provider_subscription_id = coalesce(
        request.provider_subscription_id, subscription.provider_subscription_id)
from subscription_purchase_requests request
join subscriptions subscription
    on subscription.id = request.subscription_id
where payment.provider = request.provider
  and payment.provider_transaction_id = request.provider_transaction_id
  and payment.status = 'APPLIED'
  and payment.event_type in ('PURCHASE_SUCCEEDED', 'LIFETIME_ACTIVATED')
  and payment.coverage_start_at is null;

update subscription_transactions payment
set coverage_start_at = subscription.started_at,
    coverage_end_at = case
        when payment.event_type = 'LIFETIME_ACTIVATED' then null
        else subscription.expires_at
    end,
    purchased_plan = subscription.plan,
    provider_subscription_id = subscription.provider_subscription_id
from subscriptions subscription
where payment.subscription_id = subscription.id
  and payment.status = 'APPLIED'
  and payment.event_type in ('PURCHASE_SUCCEEDED', 'LIFETIME_ACTIVATED')
  and payment.coverage_start_at is null
  and not exists (
      select 1
      from subscription_transactions later
      where later.subscription_id = payment.subscription_id
        and later.status = 'APPLIED'
        and later.event_type = 'RENEWAL_SUCCEEDED'
  );

alter table subscription_transactions
    add constraint ck_subscription_transactions_purchased_plan
        check (
            purchased_plan is null
            or purchased_plan in ('MONTHLY', 'YEARLY', 'LIFETIME')
        );

alter table subscription_transactions
    add constraint ck_subscription_transactions_coverage
        check (
            coverage_end_at is null
            or coverage_start_at is not null
            and coverage_end_at > coverage_start_at
        );

alter table subscription_transactions
    add constraint ck_subscription_transactions_provider_subscription_id
        check (
            provider_subscription_id is null
            or (
                char_length(btrim(provider_subscription_id)) > 0
                and char_length(provider_subscription_id) <= 128
            )
        );

alter table subscriptions
    add column pending_plan_confirmed boolean not null default false;

alter table subscriptions
    add column coverage_gap_start_at timestamptz;

alter table subscriptions
    add column coverage_gap_end_at timestamptz;

update subscriptions
set pending_plan_confirmed = true
where pending_plan is not null
  and pending_plan_effective_at is not null
  and expires_at is not null
  and expires_at > pending_plan_effective_at;

alter table subscriptions
    add constraint ck_subscriptions_pending_plan_confirmed
        check (
            (
                pending_plan is null
                and pending_plan_confirmed = false
            )
            or pending_plan is not null
        );

alter table subscriptions
    add constraint ck_subscriptions_coverage_gap
        check (
            (
                coverage_gap_start_at is null
                and coverage_gap_end_at is null
            )
            or (
                coverage_gap_start_at is not null
                and coverage_gap_end_at is not null
                and coverage_gap_end_at > coverage_gap_start_at
            )
        );

alter table subscription_purchase_requests
    add column attempt_id uuid;

update subscription_purchase_requests
set attempt_id = gen_random_uuid()
where attempt_id is null;

alter table subscription_purchase_requests
    alter column attempt_id set not null;

create function subscription_purchase_requests_fill_attempt_id()
returns trigger
language plpgsql
as $$
begin
    if new.attempt_id is null then
        new.attempt_id := gen_random_uuid();
    end if;
    return new;
end;
$$;

create trigger trg_subscription_purchase_requests_fill_attempt_id
    before insert on subscription_purchase_requests
    for each row
    execute function subscription_purchase_requests_fill_attempt_id();
