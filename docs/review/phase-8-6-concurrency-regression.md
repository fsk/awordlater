# Phase 8.6 concurrency, idempotency, security, and regression verification

Phase 8.6 verifies the completed Phase 8.4.4 and Phase 8.5 behavior. Phase 8.7 is not started. AI, device management, offline learning, notifications, challenges, and real payment providers remain unimplemented.

## Membership source of truth

- Account persistence stores identity, credentials, and timezone.
- Subscription persistence stores lifecycle and financial history.
- `EntitlementService` is the single membership decision point.
- `GET /v1/me.premium` remains the public JSON field and is derived from `MembershipSnapshot`.
- Authentication principals carry account id and zone only.
- `accounts.premium` is physically absent after V18.

## Transition and quota verification

`MembershipApiIT`, `MembershipIntegrationIT`, `MembershipTimezoneIT`, `EntitlementResolutionIT`, and `SubscriptionCoverageModelIT` cover Free registration, Monthly/Yearly/Lifetime Premium, cancelled renewal with remaining coverage, expiry, grace, refund, revoke, future coverage, disconnected periods, Lifetime restoration, and session observation of membership changes.

Upgrade and downgrade keep existing `usage_daily` counters. A Free account that consumed the daily limit does not receive a second Free allowance after returning from Premium. Plan replay after downgrade does not charge reminders again.

## Concurrency

`MembershipConcurrencyIT` serializes membership changes against word addition, plan creation, refund, revoke, Lifetime activation, automatic-renewal cancellation, purchase recovery, and identical plan replay. Allowed outcomes are asserted from persisted counters, word/plan counts, occupying subscriptions, and payment counts.

Five additional repeats of `SubscriptionLifecycleConcurrencyIT`, `SubscriptionCoverageModelIT`, `MembershipConcurrencyIT`, `UsageConcurrencyIT`, `EntitlementConcurrencyIT`, `SubscriptionConcurrencyIT`, and `SubscriptionRepurchaseIT` each ran 81 tests with 0 failures.

## Authorization and mock isolation

`MembershipAuthorizationIT` rejects client-supplied Premium on registration, isolates another account's subscription and refund, and keeps expired, logged-out, and invalid sessions unauthorized.

`MockPaymentProviderIsolationIT` keeps mock grants fail-closed outside an exclusive local or test profile. Mock coverage does not grant Premium when mock payments are disabled.

## SQL measurements

Isolated `clean verify` on 2026-12-31 printed:

```
MEMBERSHIP_SQL freeMe=2 premiumMe=3 freeMembership=1 premiumMembership=2 wordAddLocks=1 entitlementPrepared1=2 entitlementPrepared60=2 entitlementPrepared500=2 entitlementSelects=2
```

Word listing issued no subscription or account SELECT. Entitlement prepared-statement count stayed 2 for 1, 60, and 500 financial-history rows. A dedicated pre-Phase-8.5 `/v1/me` SQL baseline was not recaptured in this session. No index change is proposed.

## Restart recovery limitation

The mock provider is in-memory. Process restart loses unpersisted mock charges. Recovery of a claimed request with an unknown provider outcome does not authorize another charge solely because time elapsed. A real payment provider would need durable provider-side lookup; that integration is not implemented.

## Invariant mapping

| Invariant | Test |
|---|---|
| MEM-INV-01 new accounts are Free | `MembershipIntegrationIT.newAccountIsFreeAndMePremiumFollowsEntitlement` |
| MEM-INV-02 active paid period grants Premium | `MembershipApiIT.getMeDerivesPremiumFromEntitlementAndKeepsThePublicContract` |
| MEM-INV-03 unpaid gaps do not grant Premium | `MembershipApiIT` disconnected-period assertions; `PaymentCoveragePolicyTest.disconnectedPeriodsDoNotMergeAcrossAnUnpaidGap` |
| MEM-INV-04 future coverage cannot grant early | `MembershipApiIT` future-period assertions; `EntitlementResolutionIT` |
| MEM-INV-05 expired subscriptions cannot grant Premium | `MembershipApiIT` expiry assertions |
| MEM-INV-06 revoked subscriptions cannot grant Premium | `MembershipApiIT` revoke assertions; `MembershipConcurrencyIT.revokeAndLifetimeActivationVersusWordAdditionStayWithinSerializedLimits` |
| MEM-INV-07 fully refunded periods cannot grant Premium | `MembershipApiIT` refund assertions; `SubscriptionCoverageModelIT` |
| MEM-INV-08 unrelated valid coverage survives historical refunds | `SubscriptionCoverageModelIT`; `MembershipApiIT` Lifetime restoration |
| MEM-INV-09 grace is exactly 72 hours | `MembershipApiIT` grace assertions; `MembershipTimezoneIT.expirationAndGraceNearLocalMidnightFollowTheInjectedClock` |
| MEM-INV-10 repeated failure cannot extend grace | `SubscriptionLifecycleIT`; entity grace tests |
| MEM-INV-11 automatic renewal cancellation preserves paid coverage | `MembershipApiIT`; `MembershipConcurrencyIT.cancelAutoRenewalVersusWordAdditionPreservesPaidCoverage` |
| MEM-INV-12 Lifetime cannot enter grace | `SubscriptionLifecycleIT`; persistence constraints |
| MEM-INV-13 Lifetime restoration excludes refunded and expired periods | `SubscriptionCoverageModelIT.lifetimeRefundRestoresOnlyUnendedPreviousCoverage` |
| MEM-INV-14 existing sessions observe membership changes | `MembershipApiIT` same-token transitions |
| MEM-INV-15 membership changes never reset usage counters | `MembershipIntegrationIT.freeWordLimitIsTenAndPremiumDoesNotResetExistingUsage` |
| MEM-INV-16 Free word additions respect the configured limit | `MembershipIntegrationIT`; `UsageQuotaIT`; `smoke.py` |
| MEM-INV-17 Free scheduled reminders respect the configured limit | `UsageQuotaIT`; `UsageConcurrencyIT` |
| MEM-INV-18 Premium unlimited behavior uses centralized limits | `UsageQuotaIT.premiumChargesMayExceedFreeLimit`; `MembershipIntegrationIT` |
| MEM-INV-19 plan replay does not consume additional usage | `MembershipIntegrationIT.premiumPlanReplayAfterDowngradeDoesNotChargeAgain` |
| MEM-INV-20 membership-sensitive writes resolve entitlement under the account lock | `UsageService.chargeWordAddition`; `MembershipSqlMeasurementIT`; `MembershipConcurrencyIT` |
| MEM-INV-21 mock payments cannot grant production Premium | `MockPaymentProviderIsolationIT.mockCoverageDoesNotGrantPremiumWhenMockPaymentsAreDisabled` |
| MEM-INV-22 legacy account boolean is not an entitlement source | `AccountsPremiumDropIT`; `ArchitectureTest.accountEntityDoesNotContainLegacyPremiumState` |
| MEM-INV-23 duplicate financial events have no duplicate effect | `SubscriptionRepurchaseIT.duplicateOriginalPaymentAndRefundStayIdempotent` |
| MEM-INV-24 a stale worker cannot issue a duplicate payment | `SubscriptionFinancialConsistencyIT.staleWorkerCannotClaimOrChargeAfterReservationReplacement` |
| MEM-INV-25 a legitimate repurchase remains distinct from a retry | `SubscriptionRepurchaseIT.fullRefundFollowedByLegitimateRepurchaseCreatesADistinctPayment` |
| MEM-INV-26 a database failure never silently changes membership | persistence exception handling; `UsageService` does not catch entitlement failures as Free |
| MEM-INV-27 an account cannot inherit another account's entitlement | `MembershipAuthorizationIT.anotherAccountsSubscriptionCannotGrantOrLeakMembership` |
| MEM-INV-28 a rolled-back operation cannot leave partial usage | `UsageQuotaIT`; `SubscriptionLifecycleRollbackIT` |
| MEM-INV-29 no physically stored `accounts.premium` column remains | `AccountsPremiumDropIT`; `FlywaySchemaMigrationIT` |
| MEM-INV-30 the public membership JSON contract remains compatible | `MembershipApiIT`; `AccountIsolationIT`; `smoke.py` |

## Verification

Isolated `./mvnw -B -ntp clean verify` succeeded: Surefire 294, Failsafe 304, merged JaCoCo line 2438/2604 (93.63%), branch 1166/1475 (79.05%), Checkstyle 0, SpotBugs 0, ArchUnit 34. PIT: 670 mutations, 643 killed (96%, including 1 timeout), 27 survived, 0 without coverage. Isolated `smoke.py` passed on port 18080 against disposable PostgreSQL on 55432.

## Remaining limitations

- Mock exactly-once charging is a local simulation.
- There is no background scheduler.
- Claimed reservations are not released solely because time elapsed.
- Real Apple, Google, Stripe, or RevenueCat payment processing is not implemented.
- Phase 8.7 remains the final architecture review.
