# Phase 8.4.3 subscription coverage model

Phase 8.4.3 corrects review findings R50 through R59. Public HTTP authorization still uses `accounts.premium` until Phase 8.5. Mock-provider financial rules remain development policy.

## Coverage model

Applied purchase, renewal, and lifetime rows in `subscription_transactions` are the paid-coverage source of truth. `PaymentCoveragePolicy` evaluates remaining periods independently. Contiguous periods may form a pending paid plan transition. Disconnected periods are not merged across unpaid gaps.

`EntitlementService` remains the only entitlement decision point. It loads the occupying subscription and one covering payment period. Grace is evaluated only for an occupying `GRACE_PERIOD` row inside its original exclusive 72-hour window.

## Refunds

- A fully refunded period stops granting access for that interval only.
- A historical refund during grace does not move `grace_period_until` when the refunded payment is not the period that ended at `expires_at`.
- Refunding the payment whose coverage ends at the grace boundary removes grace.
- An expired subscription refund records history and leaves the row expired.
- A superseded recurring refund records history and leaves the row superseded while Lifetime remains occupying.
- Lifetime refund restoration uses remaining unended previous coverage and does not restore refunded periods.

## Purchase waiting

`awaitCharge` is a read-only status lookup. It does not acquire the account write lock. Waiting uses a monotonic deadline and bounded exponential backoff from 10 ms to 100 ms. A timeout does not call the provider again.

## Migration

V17 backfills lifetime coverage start from `occurred_at`, rejects applied recurring payments that still lack coverage, drops the obsolete gap columns, and adds `idx_subscription_transactions_paid_coverage`. The future `accounts.premium` drop is V18.

## Invariant traceability

| Invariant | Test |
|---|---|
| INV-01 refunded periods do not grant | `SubscriptionCoverageModelIT.alternatingPaidAndRefundedMonthsGrantOnlyPaidCoverage` |
| INV-02 future coverage does not grant early | `SubscriptionFinancialConsistencyIT.refundingTheCurrentPeriodKeepsALaterPaidPeriodUnavailableUntilItStarts` |
| INV-03 historical refund keeps current access | `SubscriptionFinancialConsistencyIT.refundingAnEarlyFutureRenewalKeepsTheCurrentPaidPeriod` |
| INV-04 historical refund keeps grace | `SubscriptionCoverageModelIT.historicalRefundDuringGraceKeepsTheOriginalGraceDeadline` |
| INV-05 renewal does not restore refunded coverage | `SubscriptionCoverageModelIT.renewalAfterHistoricalRefundDoesNotRestoreTheRefundedGap` |
| INV-06 cancellation keeps purchased coverage | `SubscriptionFinancialConsistencyIT.cancellingAutoRenewalKeepsAConfirmedPaidPlanTransition` |
| INV-07 refunds cannot exceed the payment | `SubscriptionCoverageModelIT.concurrentPartialRefundsCannotExceedTheOriginalAmount` and `concurrentPartialAndFullRefundsCannotExceedTheOriginalAmount` |
| INV-08 duplicate events do not duplicate effects | `SubscriptionFinancialConsistencyIT.conflictingFinancialCoverageLeavesStateUnchanged` |
| INV-09 revoked subscriptions stay revoked | `EntitlementResolutionIT.deniesPendingTerminalExpiredAndFutureGrants` |
| INV-10 expired refunds do not reactivate | `SubscriptionCoverageModelIT.expiredSubscriptionRefundRecordsHistoryWithoutReactivation` |
| INV-11 superseded rows stay superseded | `SubscriptionCoverageModelIT.supersededRecurringRefundDoesNotReactivateWhileLifetimeRemains` |
| INV-12 lifetime restoration skips refunded coverage | `SubscriptionCoverageModelIT.lifetimeRefundRestoresOnlyUnendedPreviousCoverage` |
| INV-13 gaps do not grant | `PaymentCoveragePolicyTest.disconnectedPeriodsDoNotMergeAcrossAnUnpaidGap` |
| INV-14 disconnected periods stay independent | `PaymentCoveragePolicyTest.twoAndThreeGapsStayIndependent` |
| INV-15 stale workers cannot charge | `SubscriptionFinancialConsistencyIT.staleWorkerCannotClaimOrChargeAfterReservationReplacement` |
| INV-16 failed retry cannot bypass another reservation | `SubscriptionFinancialConsistencyIT.failedRetryCannotBypassAnotherAccountsBlockingReservation` |
| INV-17 timeout does not authorize a second charge | `SubscriptionLifecycleConcurrencyIT` identical purchase replay |
| INV-18 cross-account refunds are rejected | `SubscriptionTransactionPersistenceIT.rejectsDuplicateProviderEventAndCrossAccountOwnership` |
| INV-19 rollback leaves no partial subscription | `EntitlementConcurrencyIT.uncommittedAndRolledBackChangesStayInvisible` |
| INV-20 entitlement is deterministic for persisted state | `EntitlementResolutionIT` and coverage model boundary assertions |

## Query measurements

Refund accounting after the bulk coverage queries, full refund of the latest payment, isolated `clean verify` on 2026-12-31:

| Payments | Prepared statements | Payment selects | Refund selects | Refund time |
|---|---|---|---|---|
| 1 | 15 | 4 | 2 | 14.9 ms |
| 12 | 17 | 4 | 2 | 15.2 ms |
| 60 | 17 | 4 | 2 | 10.1 ms |
| 120 | 17 | 4 | 2 | 8.7 ms |
| 500 | 17 | 4 | 2 | 8.9 ms |

The Phase 8.4.2 baseline grew linearly: 1 payment used 16 prepared statements and 2 refund selects; 500 payments used 517 prepared statements and 501 refund selects.

`EXPLAIN ANALYZE` of the covering-period lookup with 60 historical payments used `idx_subscription_transactions_paid_coverage` and finished in 0.022 ms.

`awaitCharge` issued 3 prepared statements and 0 account write locks for three status reads. Concurrent identical purchases charged once: 2 workers used 9 write locks, 8 workers used 33, and 20 workers used 81. Those locks belong to reservation, claim, charge recording, and completion. Status polling itself issued no write lock.

## Verification

Isolated `./mvnw -B -ntp clean verify` succeeded: Surefire 284, Failsafe 251, merged JaCoCo line 2387/2548 (93.68%), branch 1149/1450 (79.24%), Checkstyle 0, SpotBugs 0, ArchUnit 28. PIT: 647 mutations, 627 killed (97%, including 1 timeout), 20 survived, 0 without coverage. `SubscriptionLifecycleConcurrencyIT` passed five additional repeats of 18 tests. Isolated `smoke.py` passed on port 18080 against disposable PostgreSQL on 55432.

## Remaining limitations

- Mock exactly-once charging is a local simulation.
- There is no background scheduler.
- Claimed reservations are not released solely because time elapsed.
- An out-of-order renewal whose `periodStart` does not match the current paid end is stored as `IGNORED`. Redelivery of that same provider event id stays a replay. Later application of a previously ignored event remains OPEN under OD-026.
- Public HTTP authorization still uses `accounts.premium`.
- OD-013, OD-021, OD-022, OD-023, OD-026, OD-030, and OD-031 remain OPEN.
