# Phase 8.4.4 final subscription corrections

Phase 8.4.4 corrects review findings R60 through R65. Mock-provider financial rules remain development policy. Public membership integration is Phase 8.5.

## Findings

| ID | Status | Resolution |
|---|---|---|
| R60 Refunded period repurchase | RESOLVED | Renewal attempt identity includes the fully refunded payment count for the target period. A legitimate repurchase after a completed full refund receives a distinct provider transaction and event. Retries of the same attempt stay idempotent. |
| R61 Effective plan change validation | RESOLVED | `schedulePlanChange` promotes a due confirmed pending plan, then compares the request with `effectivePlanAt`. |
| R62 Concurrency assertions | RESOLVED | Subscription concurrency tests now assert serialized persisted outcomes, exact payment counts, and entitlement rather than weak success-or-reject checks. |
| R63 Restart recovery | RESOLVED | `SubscriptionRestartRecoveryIT` starts two independent Spring contexts against one PostgreSQL container. |
| R64 Mutation testing | PARTIALLY_RESOLVED | `RenewalPaymentAttempt` is a PIT target. `SubscriptionService`, `SubscriptionEventApplicator`, and `SubscriptionPurchaseRequestService` remain outside PIT because their transactional guarantees are verified by Testcontainers integration tests. |
| R65 Misleading entitlement methods | RESOLVED | `grantsPremiumAt` and `isWithinPaidPeriod` are removed. Lifecycle helpers remain. `EntitlementService` is the Premium decision point. |

## Payment identity

Five identities stay distinct:

1. Subscription identity: `subscriptions.id` / `provider_subscription_id`
2. Coverage period identity: `coverage_start_at` / `coverage_end_at`
3. Logical payment attempt identity: `ra-<uuid>` derived from provider subscription, period end, and fully refunded payment count
4. Provider transaction identity
5. Provider event identity

Retries reuse the same attempt identity. A completed full refund increments the refund generation, so a later legitimate purchase is a new financial request. Recorded transactions are not rewritten.

## Restart recovery limitation

The mock provider is in-memory. A process restart loses unpersisted mock charges. Recovery of a claimed request with an unknown provider outcome does not authorize another charge solely because time elapsed. A real payment provider would need durable provider-side lookup; that integration is not implemented.

## Verification

Isolated `./mvnw -B -ntp clean verify` after Phases 8.5 and 8.6 succeeded: Surefire 294, Failsafe 304. See [phase-8-6-concurrency-regression.md](phase-8-6-concurrency-regression.md).
