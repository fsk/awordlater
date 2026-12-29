# Entitlement architecture

Status: APPROVED conceptual design. Not implemented. Names are conceptual until Phase 8.

## Decision

Subscriptions are the business source of truth for paid rights. Entitlements are resolved centrally. Numeric limits are separate from boolean features. See [../adr/ADR-002-centralized-entitlement-resolution.md](../adr/ADR-002-centralized-entitlement-resolution.md) and [../adr/ADR-003-subscription-lifecycle-and-history.md](../adr/ADR-003-subscription-lifecycle-and-history.md).

## Resolution flow

```mermaid
sequenceDiagram
  participant Client
  participant API
  participant EntitlementService
  participant SubscriptionService
  participant Account
  Client->>API: authenticated request
  API->>EntitlementService: resolve(account)
  EntitlementService->>SubscriptionService: valid grants
  SubscriptionService-->>EntitlementService: active subscription state
  EntitlementService->>Account: compatibility premium flag if still required
  EntitlementService-->>API: tier, features, numeric limits
```

Until migration completes, `accounts.premium` remains a compatibility input. After migration, it must not remain an independent source of truth.

## Conceptual model

| Concept | Responsibility |
|---|---|
| MembershipTier | FREE or PREMIUM |
| SubscriptionPlan | MONTHLY, YEARLY, LIFETIME |
| SubscriptionStatus | Lifecycle state |
| SubscriptionProvider | MOCK initially; Apple/Google later |
| SubscriptionEntity | Current lifecycle |
| SubscriptionTransactionEntity | Append-only history |
| SubscriptionService | Lifecycle transitions |
| EntitlementService | Feature and limit resolution |
| Feature | Boolean capability candidates |
| PaymentProvider / MockPaymentProvider | Purchase and event intake |

Do not persist a duplicated entitlement row per feature unless implementation review proves it necessary. Do not create `subscription_plan_features`.

## Feature candidates

OFFLINE_STUDY, OFFLINE_SYNC, UNLIMITED_WORD_ADDITIONS, UNLIMITED_REMINDERS, MULTIPLE_LANGUAGE_PAIRS, MULTIPLE_DEVICES, AI_WORD_COMPLETION, SPACED_REPETITION, PERSISTENT_NOTIFICATIONS, CUSTOM_CHALLENGE_TARGET.

Numeric limits modeled separately where appropriate: daily word additions, daily vocabulary questions, language pair count, active devices, restricted applications, AI generations per day, challenge target configurability.

## Mock provider boundary

Mock purchase and webhook simulation exist only in explicitly permitted local and test environments. Production configuration must fail closed: mock events must not grant Premium.

## Migration of `accounts.premium`

APPROVED strategy outline, details OPEN until Phase 8:

1. Introduce subscriptions and entitlement resolution.
2. Backfill existing `premium = true` accounts as preserved Premium grants.
3. Keep writing or deriving the public `premium` field for API compatibility.
4. Stop treating the column as the sole authority.
5. Remove or freeze the column only after compatibility review.

Do not modify the column in Phase 7.1.

## Money and audit

APPROVED concerns, physical columns OPEN: `BigDecimal` amounts, currency, provider identifiers, event identifiers, optimistic locking, audit timestamps, refund history, expiration, payment failure handling, idempotent event processing.
