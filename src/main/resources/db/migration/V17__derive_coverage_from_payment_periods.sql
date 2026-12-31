-- Lifetime activations may omit period bounds on historical rows. The activation
-- instant is the coverage start; the end remains unbounded.
update subscription_transactions
set coverage_start_at = coalesce(coverage_start_at, occurred_at),
    purchased_plan = coalesce(purchased_plan, 'LIFETIME')
where status = 'APPLIED'
  and event_type = 'LIFETIME_ACTIVATED';

do $$
declare
    missing_recurring integer;
    missing_lifetime integer;
begin
    select count(*)
      into missing_recurring
      from subscription_transactions
     where status = 'APPLIED'
       and event_type in ('PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED')
       and (
            coverage_start_at is null
            or coverage_end_at is null
            or purchased_plan is null
       );

    if missing_recurring > 0 then
        raise exception
            'V17 cannot reconstruct coverage for % applied recurring payment(s). Dates are not invented. Reset the local development database or restore coverage from verified payment events.',
            missing_recurring;
    end if;

    select count(*)
      into missing_lifetime
      from subscription_transactions
     where status = 'APPLIED'
       and event_type = 'LIFETIME_ACTIVATED'
       and (
            coverage_start_at is null
            or purchased_plan is distinct from 'LIFETIME'
            or coverage_end_at is not null
       );

    if missing_lifetime > 0 then
        raise exception
            'V17 cannot reconstruct coverage for % applied lifetime payment(s). Dates are not invented.',
            missing_lifetime;
    end if;
end
$$;

alter table subscriptions
    drop constraint if exists ck_subscriptions_coverage_gap;

alter table subscriptions
    drop column if exists coverage_gap_start_at;

alter table subscriptions
    drop column if exists coverage_gap_end_at;

alter table subscription_transactions
    add constraint ck_subscription_transactions_applied_payment_coverage
        check (
            status <> 'APPLIED'
            or event_type not in (
                'PURCHASE_SUCCEEDED',
                'RENEWAL_SUCCEEDED',
                'LIFETIME_ACTIVATED'
            )
            or (
                coverage_start_at is not null
                and purchased_plan is not null
                and (
                    (
                        event_type = 'LIFETIME_ACTIVATED'
                        and purchased_plan = 'LIFETIME'
                        and coverage_end_at is null
                    )
                    or (
                        event_type <> 'LIFETIME_ACTIVATED'
                        and coverage_end_at is not null
                        and coverage_end_at > coverage_start_at
                    )
                )
            )
        );

-- Entitlement and refund realignment look up remaining paid periods by
-- subscription and coverage bounds. The existing recorded-at index does not
-- support that predicate.
create index idx_subscription_transactions_paid_coverage
    on subscription_transactions (subscription_id, coverage_start_at, coverage_end_at)
    where status = 'APPLIED'
      and event_type in (
          'PURCHASE_SUCCEEDED',
          'RENEWAL_SUCCEEDED',
          'LIFETIME_ACTIVATED'
      );
