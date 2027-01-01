alter table subscription_renewal_requests
  drop constraint ck_subscription_renewal_requests_status;

alter table subscription_renewal_requests
  add constraint ck_subscription_renewal_requests_status
    check (
      status in (
        'ACCEPTED',
        'CHARGED',
        'COMPLETED',
        'FAILED',
        'CANCELLED',
        'RECONCILIATION_REQUIRED',
        'PROVIDER_OUTCOME_UNKNOWN'
      )
    );

alter table subscription_renewal_requests
  add constraint ck_subscription_renewal_requests_charged_metadata
    check (
      status not in ('CHARGED', 'COMPLETED')
      or (
        provider_event_id is not null
        and provider_transaction_id is not null
        and occurred_at is not null
        and amount is not null
        and currency is not null
      )
    );

drop index uq_subscription_renewal_requests_inflight_owner;

create unique index uq_subscription_renewal_requests_inflight_owner
  on subscription_renewal_requests (owner_id)
  where status in (
    'ACCEPTED',
    'CHARGED',
    'RECONCILIATION_REQUIRED',
    'PROVIDER_OUTCOME_UNKNOWN'
  );
