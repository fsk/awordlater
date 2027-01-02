# Mutation testing

PIT runs only with the `mutation` Maven profile. It is not part of `./mvnw clean verify`.

```sh
./mvnw -Pmutation clean test org.pitest:pitest-maven:mutationCoverage
```

PIT 1.19.1 and `pitest-junit5-plugin` 1.2.2 are required for the project's JUnit Platform 1.12.2.

## Scope

Mutated production classes:

- `ReminderPlanner`
- `PlanService`
- `PlanEntity`
- `UsageService`
- `AccountService`
- `WordEntity`
- `SpacedRepetitionPolicy`
- `LearnedSuggestionPolicy`
- `RetentionPolicy`
- `AdaptiveLearningProfilePolicy`
- `WeightedCategorySelector`
- `ReactivationPolicy`
- `LearningLifecyclePolicy`
- `RecycleRetentionPolicy`
- `DeviceActivationPolicy`
- `LanguageTagPolicy`
- `WordNormalizationPolicy`
- `DeviceEntity`
- `AccountLanguagePairEntity`
- `RenewalCommand`
- `PersistenceExceptionClassifier`
- `PersistenceErrorTranslator`
- `SafeDiagnostics`
- `SubscriptionEntity`
- `SubscriptionTransactionEntity`
- `SubscriptionEventFingerprint`
- `ProviderIdentifier`
- `SubscriptionMoney`
- `UsageLimit`
- `MembershipLimits`
- `MembershipSnapshot`
- `EntitlementService`
- `MembershipPolicy`
- `MockBillingCalendar`
- `SubscriptionPurchaseRequestEntity`
- `PurchaseEligibilityPolicy`
- `RefundAccountingPolicy`
- `PaymentCoveragePolicy`
- `PaymentCoverage`
- `PaidCoverageReader`
- `FinancialEquivalencePolicy`
- `RenewalPaymentAttempt`
- `AiContentValidationPolicy`
- `AiProviderAccess`
- `MembershipEvaluation`
- `SubscriptionRenewalRequestEntity`

The run uses focused unit tests. Integration tests, MapStruct implementations, Spring configuration, DTOs without behavior, Lombok-generated methods, and benchmark infrastructure are outside the mutation scope.

Workers: 2. Timeout constant: 8000 ms. Reports: HTML and XML under `target/pit-reports/`.

## Phase 7 result

Official Phase 7 run on 2026-12-29:

| Metric | Result |
|---|---|
| Generated mutations | 193 |
| Killed | 185 (96%) |
| Survived | 8 |
| No coverage | 0 |
| Timed out | 0 |
| Runtime errors | 0 |
| Line coverage of mutated classes | 295/306 (96%) |
| Test strength | 96% |

No mandatory mutation threshold is configured.

## Phase 8.2 result

Official Phase 8.2 run on 2026-12-30 after subscription persistence landed:

| Metric | Result |
|---|---|
| Generated mutations | 325 |
| Killed | 313 (96%) |
| Survived | 12 |
| No coverage | 0 |
| Timed out | 0 |
| Runtime errors | 0 |
| Line coverage of mutated classes | 544/581 (94%) |
| Tests examined | 49 |
| Test strength | 96% |

The Phase 7 survivors remain. Additional Phase 8.2 survivors are four `SubscriptionEventFingerprint` void-call mutants: omitting the provider field write, and omitting digest updates for the null marker, length prefix, or payload. Current tests use a single `MOCK` provider and compare fingerprints rather than inspecting digest internals. No production code was excluded to raise the mutation score.

## Phase 8.3 result

Official Phase 8.3 run on 2026-12-30 after entitlement resolution landed:

| Metric | Result |
|---|---|
| Generated mutations | 382 |
| Killed | 373 (98%) |
| Survived | 9 |
| No coverage | 0 |
| Timed out | 0 |
| Runtime errors | 0 |
| Line coverage of mutated classes | 670/713 (94%) |
| Tests examined | 68 |
| Test strength | 98% |

The Phase 7 and UsageService survivors remain. The Phase 8.2 fingerprint survivors were killed by canonical SHA-256 fixtures. The remaining Phase 8.3 survivor is `UsageLimit.remaining` line 45: changing `used >= finiteValue` to `used > finiteValue` still returns `0` when `used == finiteValue`. No production code was excluded to raise the mutation score.

## Phase 8.4 result

Official Phase 8.4 run on 2026-12-30 after subscription lifecycle landed:

| Metric | Result |
|---|---|
| Generated mutations | 442 |
| Killed | 432 (98%) |
| Survived | 10 |
| No coverage | 0 |
| Timed out | 1 |
| Runtime errors | 0 |
| Line coverage of mutated classes | 819/880 (93%) |
| Tests examined | 86 |
| Test strength | 98% |

PIT counts the timed-out mutant as killed in the headline score. The timeout is `MockBillingCalendar.nextPeriodEnd` line 23: changing `periods++` to `periods--` loops until the timeout. The remaining Phase 8.4 survivor is `MockBillingCalendar.nextPeriodEnd` line 24: changing `periods > 10_000` to `periods >= 10_000` does not affect ordinary anniversary calculations. Restoration `clearPendingPlan` and Premium AI-quota boundary mutants were killed by unit tests. No production code was excluded to raise the mutation score.

## Surviving mutation analysis

1. `PersistenceExceptionClassifier.choose` line 86, three negated conditionals. Equivalent-mutation candidate: if the first PostgreSQL-constraint preference is skipped, the later `postgresWithState` fallback still selects the same exception in the current tests.
2. `PersistenceExceptionClassifier.choose` line 106, return `null` instead of the first SQLException. Equivalent-mutation candidate: this branch runs only when no collected SQLException has SQLSTATE, and `classify()` then reports a null SQLSTATE either way.
3. `PersistenceExceptionClassifier.walk` lines 142-143, `BatchUpdateException` next-exception enqueue. Equivalent-mutation candidate: `BatchUpdateException` is a `SQLException`, so `getNextException()` is already visited.
4. `PersistenceExceptionClassifier.walk` line 122, empty list for a null throwable. Defensive branch: `classify(null)` already returns `UNKNOWN`.
5. `UsageService.chargeWordAddition` line 45, removed `validateCharge`. Non-critical under current constants: word addition always charges `1`, and `dailyLimit` is at least `1`. The database upsert still enforces the daily limit.

The previous `08xxx` connection survivors disappeared after classification started using structured SQLSTATE before generic wrappers. ReminderPlanner shuffle mutants were killed by deterministic seeded order assertions.

No production code was excluded to raise the mutation score.

## Phase 8.6 result

Official Phase 8.6 run on 2026-12-31 after membership integration and repurchase-identity tests:

| Metric | Result |
|---|---|
| Generated mutations | 670 |
| Killed | 643 (96%, including 1 timeout) |
| Survived | 27 |
| No coverage | 0 |
| Timed out | 1 |
| Line coverage of mutated classes | 1176/1256 (94%) |
| Tests examined | 105 |
| Test strength | 96% |

`RenewalPaymentAttempt` was added. Existing targets were preserved. Orchestration classes `SubscriptionService`, `SubscriptionEventApplicator`, and `SubscriptionPurchaseRequestService` remain outside PIT because their transactional guarantees are verified by Testcontainers integration tests.

The remaining `RenewalPaymentAttempt` survivor is the maximum-length guard. Generated identities are `ra-` plus a UUID and cannot exceed `ProviderIdentifier.MAX_LENGTH`. Other survivors remain the previous PersistenceExceptionClassifier, UsageService, UsageLimit, MockBillingCalendar, and coverage-policy cases. No production method was excluded to raise the score. The mutation score moved from 97% to 96% after `UsageService` began resolving `EntitlementService` and after the new identity helper was added. Quality gates were not lowered.

## Phase 8.4.3 result

Official Phase 8.4.3 run on 2026-12-31 after payment-period coverage changes:

| Metric | Result |
|---|---|
| Generated mutations | 647 |
| Killed | 627 (97%, including 1 timeout) |
| Survived | 20 |
| No coverage | 0 |
| Timed out | 1 |
| Line coverage of mutated classes | 1132/1205 (94%) |
| Tests examined | 104 |
| Test strength | 97% |

`PaidCoverageReader` was added. Existing targets were preserved. Orchestration classes remain outside PIT because their transactional guarantees are verified by Testcontainers integration tests.

Remaining survivors are the previous PersistenceExceptionClassifier, UsageService, UsageLimit, and MockBillingCalendar cases, plus equivalent coverage-policy ordering and short-circuit branches. No production method was excluded to raise the score.

## Phase 8.4.2 result

Official Phase 8.4.2 run on 2026-12-31 after subscription financial consistency hardening:

| Metric | Result |
|---|---|
| Generated mutations | 632 |
| Killed | 611 (97%, including 1 timeout) |
| Survived | 16 |
| No coverage | 5 |
| Timed out | 1 |
| Line coverage of mutated classes | 1083/1156 (94%) |
| Tests examined | 100 |
| Test strength | 97% |

`PaymentCoveragePolicy` and `FinancialEquivalencePolicy` were added. Existing targets were preserved. Orchestration classes remain outside PIT because their transactional guarantees are verified by Testcontainers integration tests.

Remaining meaningful survivors and no-coverage mutants are listed in the Phase 8.4.2 review. The previous PersistenceExceptionClassifier, UsageService, UsageLimit, and MockBillingCalendar survivors remain. New survivors are mostly equivalent ordering or short-circuit branches. No production method was excluded to raise the score.

## Phase 8.4.1 result

Official Phase 8.4.1 run on 2026-12-31 after subscription lifecycle hardening:

| Metric | Result |
|---|---|
| Generated mutations | 516 |
| Killed | 506 (98%) |
| Survived | 10 |
| No coverage | 0 |
| Timed out | 1 |
| Runtime errors | 0 |
| Line coverage of mutated classes | 904/974 (93%) |
| Tests examined | 92 |
| Test strength | 98% |

Existing targets were preserved. `PurchaseEligibilityPolicy` and `RefundAccountingPolicy` were added. Orchestration classes `SubscriptionService`, `SubscriptionEventApplicator`, `SubscriptionEventProcessor`, `SubscriptionHistoryWriter`, and `SubscriptionPurchaseRequestService` remain outside PIT because their guarantees are verified by Testcontainers integration tests excluded from the mutation profile.

Per-class results for the new and critical financial classes:

| Class | Generated | Killed | Survived | No coverage |
|---|---|---|---|---|
| `PurchaseEligibilityPolicy` | 8 | 8 | 0 | 0 |
| `RefundAccountingPolicy` | 29 | 29 | 0 | 0 |
| `SubscriptionEntity` | 113 | 113 | 0 | 0 |
| `SubscriptionPurchaseRequestEntity` | 35 | 35 | 0 | 0 |
| `SubscriptionTransactionEntity` | 19 | 19 | 0 | 0 |
| `SubscriptionMoney` | 10 | 10 | 0 | 0 |
| `SubscriptionEventFingerprint` | 27 | 27 | 0 | 0 |
| `MockBillingCalendar` | 8 | 7 | 1 | 0 |
| `EntitlementService` | 9 | 9 | 0 | 0 |
| `MembershipPolicy` | 8 | 8 | 0 | 0 |

`RefundAccountingPolicy` survivors were killed by decimal equality, remaining-zero, and null original-amount tests. The Phase 8.4 `MockBillingCalendar` timeout and boundary survivors remain. No mutation threshold was lowered. No production class was excluded to raise the score.

## Phase 11.1 result

Official Phase 11.1 run on 2026-12-31 after AI dictionary infrastructure and expanded unit tests:

| Metric | Result |
|---|---|
| Generated mutations | 905 |
| Killed | 862 (95%, including 1 timeout) |
| Survived | 35 |
| No coverage | 8 |
| Timed out | 1 |
| Runtime errors | 0 |
| Line coverage of mutated classes | 1521/1650 (92%) |
| Tests examined | 162 |
| Test strength | 96% |

`AiContentValidationPolicy`, `AiProviderAccess`, `MembershipEvaluation`, and `SubscriptionRenewalRequestEntity` were added. Orchestration classes remain outside PIT because their transactional guarantees are verified by Testcontainers integration tests.

Per-class results for the new mutation targets:

| Class | Generated | Killed | Survived | No coverage |
|---|---|---|---|---|
| `AiProviderAccess` | 17 | 17 | 0 | 0 |
| `AiContentValidationPolicy` | 66 | 64 | 2 | 0 |
| `MembershipEvaluation` | 1 | 1 | 0 | 0 |
| `SubscriptionRenewalRequestEntity` | 70 | 64 | 2 | 4 |
| `WordEntity` | 7 | 7 | 0 | 0 |

The two `AiContentValidationPolicy` survivors replace `supported(...)` with `true`. Every current enum value is accepted, so a null classification is the only rejecting input and the helper is otherwise equivalent. Remaining survivors are the previous PersistenceExceptionClassifier, UsageService, UsageLimit, MockBillingCalendar, PaymentCoveragePolicy, FinancialEquivalencePolicy, DeviceEntity, LanguageTagPolicy, RenewalPaymentAttempt, PaidCoverageReader, and PaymentCoverage cases, plus two `SubscriptionRenewalRequestEntity` mutants. No production method was excluded to raise the score. No mutation threshold was lowered.

## Phase 12.1 result

Official Phase 12.1 run on 2027-01-02 after AI reliability hardening and learning policies:

| Metric | Result |
|---|---|
| Generated mutations | 933 |
| Killed | 886 (95%, including 1 timeout) |
| Survived | 39 |
| No coverage | 8 |
| Timed out | 1 |
| Runtime errors | 0 |
| Line coverage of mutated classes | 1548/1682 (92%) |
| Tests examined | 171 |
| Test strength | 96% |

`SpacedRepetitionPolicy` and `LearnedSuggestionPolicy` were added. SQL reservation and lease expiration remain outside PIT because those guarantees are verified by Testcontainers integration tests.

| Class | Generated | Killed | Survived | No coverage |
|---|---|---|---|---|
| `SpacedRepetitionPolicy` | 14 | 14 | 0 | 0 |
| `LearnedSuggestionPolicy` | 4 | 4 | 0 | 0 |
| `WordEntity` | 9 | 9 | 0 | 0 |
| `AiProviderAccess` | 25 | 21 | 4 | 0 |
| `AiContentValidationPolicy` | 66 | 64 | 2 | 0 |

The four `AiProviderAccess` survivors are arithmetic and boundary mutants in `validateStartup` lease and reservation duration checks. The two `AiContentValidationPolicy` survivors remain the previous `supported(...)` cases. No production method was excluded to raise the score. No mutation threshold was lowered.

## Phase 12.2–12.6 result

Official run on 2027-01-02 from an isolated source copy after Phase 12.7–12.9, including `ReactivationPolicy`, `LearningLifecyclePolicy`, and `WordEntity` revision assertions:

| Metric | Result |
|---|---|
| Generated mutations | 1,034 |
| Killed | 983 (95%, including 1 timeout) |
| Survived | 42 |
| No coverage | 9 |
| Timed out | 1 |
| Runtime errors | 0 |
| Line coverage of mutated classes | 1,653/1,802 (92%) |
| Tests examined | 188 |
| Test strength | 96% |

| Class | Generated | Killed | Survived | No coverage |
|---|---|---|---|---|
| `AdaptiveLearningProfilePolicy` | 32 | 32 | 0 | 0 |
| `WeightedCategorySelector` | 25 | 22 | 3 | 0 |
| `RetentionPolicy` | 14 | 14 | 0 | 0 |
| `SpacedRepetitionPolicy` | 15 | 15 | 0 | 0 |
| `LearnedSuggestionPolicy` | 4 | 4 | 0 | 0 |
| `ReactivationPolicy` | included in the 1,034 total | all killed | 0 | 0 |
| `LearningLifecyclePolicy` | included in the 1,034 total | all killed | 0 | 0 |

The three `WeightedCategorySelector` survivors are equivalent: negating `best == null` still selects the first category because the initial score is `Integer.MIN_VALUE`; changing `<` to `<=` on enum ordinals never distinguishes two categories; returning an empty map from an already empty weight map does not change selection. Remaining survivors are the previous PersistenceExceptionClassifier, UsageService, UsageLimit, MockBillingCalendar, PaymentCoveragePolicy, FinancialEquivalencePolicy, DeviceEntity, LanguageTagPolicy, RenewalPaymentAttempt, PaidCoverageReader, PaymentCoverage, AiContentValidationPolicy, AiProviderAccess, and SubscriptionRenewalRequestEntity cases. `WordEntity.reactivate()` without a timestamp is unused by production services; `LearnedWordService` and retention failure call `reactivate(Instant)`. No production method was excluded to raise the score. No mutation threshold was lowered.
