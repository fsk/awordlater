# Phase 8.4.2 subscription financial consistency

Phase 8.4.2 corrects review findings R42 through R49. Public HTTP authorization still uses `accounts.premium` until Phase 8.5. Real Apple and Google integrations remain deferred. Mock-provider financial rules in this phase are development policy, not finalized commercial or legal policy.

## Payment coverage

Each applied purchase, lifetime activation, and renewal stores `coverage_start_at`, `coverage_end_at`, `purchased_plan`, and `provider_subscription_id` when the verified event supplies them. Refunds attach to the original financial transaction. Remaining paid coverage is recomputed from those periods. Half-open intervals use `start <= now < end`.

A fully refunded future renewal does not revoke a still-valid current period. A fully refunded historical period does not revoke unrelated current coverage. A refunded current period does not grant a later paid period before that period starts. Disconnected remaining periods keep an unpaid gap: `coverage_gap_start_at` and `coverage_gap_end_at` deny access during the gap while preserving the later paid period.

Partial refunds below the original amount keep the approved entitlement behavior. Cumulative partial refunds that equal the original amount apply the same consequences as a full refund of that payment.

V16 does not invent renewal coverage that cannot be reconstructed. If any applied recurring payment on a subscription still lacks coverage, refund consequences fall back to the previous latest-payment rule for that subscription.

## Paid plan transitions

`pending_plan_confirmed` distinguishes an unpaid scheduled change from a confirmed paid future plan. Disabling automatic renewal clears only an unpaid pending change. A confirmed paid transition remains until its boundary, even when no scheduler is running. Voluntary cancellation does not start the 72-hour payment-failure grace period.

## Purchase reservation and claim

New purchases and failed-request retries use the same blocking-reservation check under the account lock. A claim is atomic and returns `ACQUIRED`, `ALREADY_CLAIMED`, or `REJECTED`. The provider is called only after `ACQUIRED` and after the claim transaction commits. `attempt_id` fences a reopened request so a stale worker cannot claim, charge, or fail the newer attempt. Claim at `reserved_until` is rejected. A claimed request with an unknown provider outcome stays recoverable as `CHARGED` or `RECONCILIATION_REQUIRED` and is not treated as an ordinary failure.

Concurrent callers of the same attempt that lose the claim wait for the winner to record the charge, then replay without a second logical charge.

## Financial identity and timestamps

Financial equivalence compares provider, transaction id, event type, plan, provider subscription id, amount, currency, and coverage timestamps for payments. Refunds compare the original transaction reference and treat a null supplied amount or currency as derived equivalence. Monetary values use `BigDecimal.compareTo`. Timestamps compare at PostgreSQL microsecond precision.

Locally generated refund and revoke events use the injected clock. An idempotent replay reuses the persisted occurrence timestamp. Purchase time, coverage bounds, refund time, revoke time, and recording time remain distinct.

## Verification

Isolated `./mvnw -B -ntp clean verify` succeeded: Surefire 273, Failsafe 222, merged JaCoCo line 2304/2484 (92.75%), branch 1123/1444 (77.77%), Checkstyle 0, SpotBugs 0, ArchUnit 28. PIT: 632 mutations, 611 killed (97%, including 1 timeout), 16 survived, 5 without coverage. `SubscriptionLifecycleConcurrencyIT` passed five additional repeats of 18 tests. Isolated `smoke.py` passed on port 18080 against disposable PostgreSQL on 55432.

## Remaining limitations

- Mock exactly-once charging is a local simulation, not a real-provider guarantee.
- There is no background scheduler.
- A claimed reservation is not released solely because time elapsed.
- Public HTTP authorization still uses `accounts.premium`.
- OD-013, OD-021, OD-022, OD-023, OD-026, OD-030, and OD-031 remain OPEN.
